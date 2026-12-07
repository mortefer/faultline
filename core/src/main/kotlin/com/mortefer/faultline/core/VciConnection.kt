package com.mortefer.faultline.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

/**
 * The diagnostic channel inside TLS (docs/PROTOCOL.md 5.2–5.9): length-prefixed messages,
 * one reader thread that routes them.
 *
 * - Replies to control commands (`06`, `10`–`13`) go to one queue; control commands are serialised.
 * - Primitive results (`03`) and status events (`04`) go to a queue per primitive handle (hCoP).
 * - The unprompted greeting (`0E`) completes [greeting].
 */
class VciConnection(
    private val socket: SSLSocket,
    private val log: VciLog,
) : Closeable {
    private val output = DataOutputStream(BufferedOutputStream(socket.outputStream))
    private val input = DataInputStream(BufferedInputStream(socket.inputStream))
    private val replies = LinkedBlockingQueue<ByteArray>()
    private val primitiveQueues = ConcurrentHashMap<Long, LinkedBlockingQueue<ByteArray>>()
    private val controlLock = Any()
    private val nextHcop = AtomicLong(0x10)

    /** The `0E` greeting the VNCI sends right after the handshake. */
    val greeting = CompletableFuture<ByteArray>()

    @Volatile
    var failure: Throwable? = null
        private set

    @Volatile
    private var closed = false

    private val reader =
        Thread(::readLoop, "vnci-reader").apply {
            isDaemon = true
            start()
        }

    private fun readLoop() {
        try {
            socket.soTimeout = 0 // the reader blocks; callers have their own timeouts
            while (!closed) {
                val length = input.readInt()
                if (length < 0 || length > MAX_MESSAGE) throw VciException("bad message length $length")
                val msg = ByteArray(length).also { input.readFully(it) }
                dispatch(msg)
            }
        } catch (e: Exception) {
            if (!closed) {
                failure = if (e is EOFException) VciException("VNCI closed the connection", e) else e
                log.log("vci   reader stopped: $failure")
                primitiveQueues.values.forEach { it.offer(POISON) }
                replies.offer(POISON)
            }
        }
    }

    private fun dispatch(msg: ByteArray) {
        if (msg.isEmpty()) {
            // Seen once from the VNCI before it stopped answering (FINDINGS 8.6).
            log.log("vci   <- empty message")
            return
        }
        log.log("vci   <- ${msg.toHex()}")
        val cmd = msg.u8(0)
        when {
            cmd == CMD_GREETING -> {
                greeting.complete(msg)
            }

            (cmd == CMD_RESULT || cmd == CMD_STATUS) && msg.size >= 7 -> {
                val hcop = msg.u32(3)
                val queue = primitiveQueues[hcop]
                if (queue != null) queue.offer(msg) else log.log("vci   (no one waits for hCoP ${hcop.toString(16)})")
            }

            cmd and 0x80 != 0 -> {
                replies.offer(msg)
            }

            else -> {
                log.log("vci   (unexpected message, ignored)")
            }
        }
    }

    internal fun send(msg: ByteArray) {
        failure?.let { throw VciException("connection lost: $it", it) }
        synchronized(output) {
            log.log("vci   -> ${msg.toHex()}")
            output.writeInt(msg.size)
            output.write(msg)
            output.flush()
        }
    }

    /** Sends a control command and waits for its `cmd | 0x80` reply. */
    internal fun control(
        msg: ByteArray,
        timeoutMs: Long = CONTROL_TIMEOUT_MS,
    ): ByteArray =
        synchronized(controlLock) {
            replies.clear()
            send(msg)
            val reply =
                replies.poll(timeoutMs, TimeUnit.MILLISECONDS)
                    ?: throw VciException("no reply to command 0x%02x within %d ms".format(msg.u8(0), timeoutMs))
            if (reply === POISON) throw VciException("connection lost: $failure", failure)
            if (reply.u8(0) != (msg.u8(0) or 0x80)) {
                throw VciException("reply 0x%02x to command 0x%02x".format(reply.u8(0), msg.u8(0)))
            }
            reply
        }

    internal fun newPrimitive(): Pair<Long, BlockingQueue<ByteArray>> {
        val hcop = nextHcop.getAndIncrement()
        val queue = LinkedBlockingQueue<ByteArray>()
        primitiveQueues[hcop] = queue
        failure?.let { queue.offer(POISON) }
        return hcop to queue
    }

    internal fun endPrimitive(hcop: Long) {
        primitiveQueues.remove(hcop)
    }

    // ------------------------------------------------------------------ IoCtl (5.5)

    /** PDUIoCtl without a link. Returns the reply; the value is at offset 8 (see [ioctlValue]). */
    fun ioctl(
        id: Int,
        param: ByteArray = ByteArray(8),
    ): ByteArray {
        require(param.size == 8)
        val msg = byteArrayOf(CMD_IOCTL.toByte(), 0xFF.toByte(), 0xFF.toByte(), id.toByte()) + param
        val reply = control(msg)
        if (reply.size < 12 || reply.u8(3) != id) throw VciException("bad IoCtl reply ${reply.toHex()}")
        return reply
    }

    // ------------------------------------------------------------------ links (5.6)

    /** Creates a ComLogicalLink of [linkType] ([ComParams.LINK_ISOTP] / [ComParams.LINK_TP20]); returns its handle. */
    fun createLink(linkType: Int): Int {
        val msg =
            byteArrayOf(CMD_CREATE_LINK.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x06, 0x0E) + ByteArray(8) +
                byteArrayOf(linkType.toByte())
        return control(msg).u16(1)
    }

    /** Sends a SetComParams block from [ComParams] with the link handle patched in. */
    fun setComParams(
        link: Int,
        block: ByteArray,
    ) {
        require(block.u8(0) == CMD_SET_COMPARAMS)
        val msg = block.copyOf().also { it.putU16(1, link) }
        checkStatus(control(msg), "SetComParams")
    }

    fun disconnectLink(link: Int) = checkStatus(control(linkCommand(CMD_DISCONNECT_LINK, link)), "DisconnectLink")

    fun destroyLink(link: Int) = checkStatus(control(linkCommand(CMD_DESTROY_LINK, link)), "DestroyLink")

    private fun linkCommand(
        cmd: Int,
        link: Int,
    ) = ByteArray(3).also {
        it[0] = cmd.toByte()
        it.putU16(1, link)
    }

    private fun checkStatus(
        reply: ByteArray,
        what: String,
    ) {
        // Replies seen: 9x <handle 2> then zeros. Treat any non-zero byte after the handle as an error. (verify)
        if (reply.size > 3 && reply.copyOfRange(3, reply.size).any { it != 0.toByte() }) {
            throw VciException("$what failed: ${reply.toHex()}")
        }
    }

    override fun close() {
        closed = true
        try {
            socket.close()
        } catch (_: Exception) {
        }
        reader.join(1000)
    }

    companion object {
        internal const val CMD_START_PRIMITIVE = 0x02
        internal const val CMD_RESULT = 0x03
        internal const val CMD_STATUS = 0x04
        internal const val CMD_IOCTL = 0x06
        internal const val CMD_GREETING = 0x0E
        internal const val CMD_CREATE_LINK = 0x10
        internal const val CMD_DESTROY_LINK = 0x11
        internal const val CMD_SET_COMPARAMS = 0x12
        internal const val CMD_DISCONNECT_LINK = 0x13
        private const val MAX_MESSAGE = 1 shl 20
        private const val CONTROL_TIMEOUT_MS = 5000L

        /** Marker put into queues when the connection dies, so waiters wake up. */
        internal val POISON = ByteArray(0)

        fun ioctlValue(reply: ByteArray): Long = reply.u32(8)
    }
}
