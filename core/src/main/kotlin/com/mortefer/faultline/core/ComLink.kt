package com.mortefer.faultline.core

import java.io.Closeable
import java.util.concurrent.TimeUnit

/** One response a module sent (`03` result, docs/PROTOCOL.md 5.9). */
data class ModuleResponse(
    /** Response CAN ID, e.g. 0x77E. */
    val canId: Long,
    /** Which expected-response entry matched: 0 = positive, 1/2 = negative (UDS). */
    val acceptanceId: Long,
    val data: ByteArray,
) {
    val negative: Boolean get() = data.isNotEmpty() && data.u8(0) == 0x7F

    /** Negative response code, or null for a positive response. */
    val nrc: Int? get() = if (negative && data.size >= 3) data.u8(2) else null

    override fun toString() = "%03X: %s".format(canId, data.toHex())

    override fun equals(other: Any?) =
        other is ModuleResponse && canId == other.canId && acceptanceId == other.acceptanceId &&
            data.contentEquals(other.data)

    override fun hashCode() = 31 * canId.hashCode() + data.contentHashCode()
}

/** What one primitive produced. */
data class PrimitiveOutcome(
    val responses: List<ModuleResponse>,
    /** Status codes other than "executing"/"finished", e.g. 0x0133 no response, 0x1770 TP2.0 channel closed. */
    val errorCodes: List<Int>,
    /** True if the VNCI never reported "finished" within the client timeout. */
    val timedOut: Boolean,
) {
    val noResponse: Boolean get() = responses.isEmpty()
}

/**
 * An open ComLogicalLink (create → SetComParams → STARTCOMM … STOPCOMM → disconnect → destroy).
 * Not thread-safe: one request at a time per link.
 */
class ComLink internal constructor(
    private val vci: VciConnection,
    val handle: Int,
    val description: String,
    private val functional: Boolean,
    private val log: VciLog,
    val protocol: LinkProtocol = LinkProtocol.UDS,
) : Closeable {
    private var started = false

    /**
     * Set when a request got no final status within the client timeout. The VNCI then still has that
     * request pending; sending more on this link made it stop answering altogether (module 62 on the A6,
     * 2026-12-01), so [request] refuses further requests and the caller should close the link.
     */
    @Volatile
    var stalled = false
        private set

    internal fun start() {
        val outcome = run(Primitive.CopType.START_COMM, ByteArray(0), emptyList(), 0, START_STOP_TIMEOUT_MS)
        if (outcome.timedOut || outcome.errorCodes.isNotEmpty()) {
            throw VciException("STARTCOMM on $description failed: $outcome")
        }
        started = true
    }

    /**
     * Sends one request (UDS, or KWP on a TP2.0 link) and collects every response until the VNCI
     * reports the primitive finished. Physical links normally yield one response; functional
     * links one per module.
     */
    fun request(
        data: ByteArray,
        allowClear: Boolean = false,
        timeoutMs: Long = if (protocol == LinkProtocol.KWP_TP20) TP20_REQUEST_TIMEOUT_MS else REQUEST_TIMEOUT_MS,
    ): PrimitiveOutcome {
        SafetyPolicy.check(data, protocol, allowClear)
        check(started) { "link not started" }
        if (stalled) throw VciException("$description stopped answering (an earlier request got no answer)")
        val receiveCycles = if (functional) Primitive.RECEIVE_UNTIL_TIMEOUT else 1L
        val expected =
            when (protocol) {
                LinkProtocol.UDS -> Primitive.udsExpected(data.u8(0))
                LinkProtocol.KWP_TP20 -> Primitive.TP20_EXPECTED
            }
        val outcome = run(Primitive.CopType.SEND_RECV, data, expected, receiveCycles, timeoutMs)
        if (outcome.timedOut) {
            stalled = true
            log.log(
                "link  $description: no answer to ${data.toHex()} within $timeoutMs ms; no more requests on this link",
            )
        }
        return outcome
    }

    private fun run(
        type: Primitive.CopType,
        data: ByteArray,
        expected: List<Primitive.Expected>,
        receiveCycles: Long,
        timeoutMs: Long,
    ): PrimitiveOutcome {
        val (hcop, queue) = vci.newPrimitive()
        try {
            vci.send(
                // ODIS sets byte 19 on functional SENDRECV (and some physical ones); STARTCOMM/STOPCOMM never.
                Primitive.build(
                    handle,
                    hcop,
                    type,
                    data,
                    expected,
                    receiveCycles,
                    tempParamFlag = functional && type == Primitive.CopType.SEND_RECV,
                ),
            )
            val responses = mutableListOf<ModuleResponse>()
            val errors = mutableListOf<Int>()
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = deadline - System.currentTimeMillis()
                val msg = if (left > 0) queue.poll(left, TimeUnit.MILLISECONDS) else null
                if (msg == null) return PrimitiveOutcome(responses, errors, timedOut = true)
                if (msg === VciConnection.POISON) throw VciException("connection lost", vci.failure)
                when (msg.u8(0)) {
                    VciConnection.CMD_RESULT -> {
                        val response = Primitive.parseResult(msg)
                        // "Response pending" is not the answer; keep waiting (never seen passed through by the VNCI).
                        if (response?.nrc == NRC_RESPONSE_PENDING) {
                            log.log("link  $description response pending")
                        } else if (response != null) {
                            responses += response
                        }
                    }

                    VciConnection.CMD_STATUS -> {
                        val status = Primitive.parseStatus(msg) ?: continue
                        if (status.final) return PrimitiveOutcome(responses, errors, timedOut = false)
                        if (status.code != Primitive.STATUS_EXECUTING) {
                            log.log("link  $description status 0x%04x".format(status.code))
                            errors += status.code
                        }
                    }
                }
            }
        } finally {
            vci.endPrimitive(hcop)
        }
    }

    override fun close() {
        try {
            if (started) {
                when (protocol) {
                    LinkProtocol.UDS -> {
                        run(Primitive.CopType.STOP_COMM, ByteArray(0), emptyList(), 0, START_STOP_TIMEOUT_MS)
                    }

                    // ODIS ends a TP2.0 session with KWP 82 (StopCommunication) inside STOPCOMM; reply C2.
                    LinkProtocol.KWP_TP20 -> {
                        run(
                            Primitive.CopType.STOP_COMM,
                            byteArrayOf(0x82.toByte()),
                            Primitive.STOP_EXPECTED,
                            1,
                            START_STOP_TIMEOUT_MS,
                        )
                    }
                }
            }
        } catch (e: Exception) {
            log.log("link  STOPCOMM on $description failed: $e")
        }
        started = false
        try {
            vci.disconnectLink(handle)
            vci.destroyLink(handle)
        } catch (e: Exception) {
            log.log("link  closing $description failed: $e")
        }
    }

    companion object {
        private const val START_STOP_TIMEOUT_MS = 5000L

        // The VNCI waits on its own while a module answers "response pending": 5F took 11.3 s for 19 02 04
        // (FINDINGS 11). Our timeout must be longer than that, or the late answer is lost.
        private const val REQUEST_TIMEOUT_MS = 30000L

        // ODIS's slowest TP2.0 answer on the A6 was ~1 s (FINDINGS 8.3 captures).
        private const val TP20_REQUEST_TIMEOUT_MS = 10000L
        private const val NRC_RESPONSE_PENDING = 0x78
    }
}
