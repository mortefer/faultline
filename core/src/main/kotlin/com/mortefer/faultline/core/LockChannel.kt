package com.mortefer.faultline.core

import java.io.Closeable
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The clear-text lock channel on TCP 6154 (docs/PROTOCOL.md section 4).
 *
 * Claims the VNCI for this client and keeps the claim alive with LOCK SIGN every 5 s.
 * The VNCI serves one client at a time.
 */
class LockChannel(
    private val host: String,
    private val log: VciLog,
    private val port: Int = PORT,
    private val socketFactory: () -> Socket = { Socket() },
) : Closeable {
    /** Session ID chosen by the client, 8 upper-case hex digits (like ODIS). */
    val sid: String = ByteArray(4).also { SecureRandom().nextBytes(it) }.toHex("").uppercase()

    /** Reply to REQUEST MODULES, e.g. `image=34.0r00-16207-3691&D-PDU-API=34.0.0`. */
    var modules: String = ""
        private set

    private var socket: Socket? = null
    private var signer: ScheduledExecutorService? = null
    private var locked = false

    fun open(timeoutMs: Int = 5000) {
        val s = socketFactory()
        s.connect(InetSocketAddress(host, port), timeoutMs)
        s.soTimeout = timeoutMs
        socket = s
        val reply = call(CMD_LOCK_REQUEST, LOCK_REQUEST_PARAM, "LOCK REQUEST;SID=$sid".toByteArray())
        if (!reply.contains("accepted")) {
            throw VciException("VNCI refused the lock ('$reply'). Is ODIS or another client connected?")
        }
        locked = true
        call(CMD_SET_TIME, 0, setTimeBody())
        modules = call(CMD_REQUEST_MODULES, 0, "REQUEST MODULES;SID=$sid".toByteArray())
        signer =
            Executors
                .newSingleThreadScheduledExecutor { r -> Thread(r, "vnci-lock-sign").apply { isDaemon = true } }
                .also { it.scheduleAtFixedRate(::sign, SIGN_PERIOD_S, SIGN_PERIOD_S, TimeUnit.SECONDS) }
    }

    private fun sign() {
        try {
            val reply = call(CMD_LOCK_SIGN, 0, "LOCK SIGN;SID=$sid".toByteArray())
            if (!reply.contains("alive")) log.log("lock  LOCK SIGN unexpected reply '$reply'")
        } catch (e: Exception) {
            log.log("lock  LOCK SIGN failed: $e")
        }
    }

    @Synchronized
    private fun call(
        cmd: Int,
        param: Int,
        body: ByteArray,
    ): String {
        val s = socket ?: throw VciException("lock channel not open")
        require(body.size <= FRAME_LEN - HEADER_LEN) { "lock body too long" }
        val frame = ByteArray(FRAME_LEN)
        frame.putU32(0, FRAME_LEN.toLong())
        frame.putU32(4, cmd.toLong())
        frame.putU32(8, param.toLong())
        body.copyInto(frame, HEADER_LEN)
        if (cmd != CMD_LOCK_SIGN) log.log("lock  -> cmd $cmd param $param '${describe(body)}'")
        s.getOutputStream().apply {
            write(frame)
            flush()
        }
        val input = DataInputStream(s.getInputStream())
        val length = input.readInt()
        if (length < HEADER_LEN || length > 4096) throw VciException("lock reply with bad length $length")
        val rest = ByteArray(length - 4).also { input.readFully(it) }
        val replyCmd = rest.u32(0)
        if (replyCmd != (cmd.toLong() or REPLY_BIT)) {
            throw VciException("lock reply to cmd $cmd has cmd 0x${replyCmd.toString(16)}")
        }
        val text = rest.copyOfRange(8, rest.size).nulSeparatedStrings().joinToString(" | ")
        if (cmd != CMD_LOCK_SIGN) log.log("lock  <- '$text'")
        return text
    }

    private fun describe(body: ByteArray) = body.asciiOrNull() ?: body.toHex()

    /** 4 zero bytes, then local wall-clock time encoded as if it were UTC (what ODIS sends). */
    private fun setTimeBody(): ByteArray =
        ByteArray(8).also { it.putU32(4, LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)) }

    override fun close() {
        signer?.shutdownNow()
        signer = null
        if (locked) {
            try {
                call(CMD_LOCK_RELEASE, 0, "LOCK RELEASE;SID=$sid".toByteArray())
            } catch (e: Exception) {
                log.log("lock  LOCK RELEASE failed: $e")
            }
            locked = false
        }
        socket?.close()
        socket = null
    }

    companion object {
        const val PORT = 6154
        private const val FRAME_LEN = 175
        private const val HEADER_LEN = 12
        private const val REPLY_BIT = 0x80000000L
        private const val CMD_LOCK_REQUEST = 0
        private const val CMD_LOCK_RELEASE = 1
        private const val CMD_LOCK_SIGN = 2
        private const val CMD_REQUEST_MODULES = 3
        private const val CMD_SET_TIME = 5
        private const val LOCK_REQUEST_PARAM = 15000 // same value ODIS sends (lock timeout in ms?)
        private const val SIGN_PERIOD_S = 5L
    }
}
