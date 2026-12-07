package com.mortefer.faultline.core

/** Encoding of `02` StartComPrimitive and decoding of `03` / `04` (docs/PROTOCOL.md 5.7–5.9). */
internal object Primitive {
    enum class CopType(
        val code: Int,
    ) {
        START_COMM(0x01),
        STOP_COMM(0x02),
        SEND_RECV(0x04),
    }

    /** One expected-response entry; [maskPattern] pairs are (mask, pattern) per response byte. */
    data class Expected(
        val negative: Boolean,
        val acceptanceId: Int,
        val maskPattern: List<Pair<Int, Int>>,
    )

    /** NumReceiveCycles ODIS uses on functional links: keep receiving until the VNCI's timeout. */
    const val RECEIVE_UNTIL_TIMEOUT = 0xFFFFFFFEL

    const val STATUS_EXECUTING = 0x00C9

    private const val HEADER_LEN = 30

    /** ODIS's UDS entries: positive `[FF,sid+40]`, negative `[FF,7F][FF,sid]` twice (accept 1 and 2). */
    fun udsExpected(sid: Int): List<Expected> {
        val negative = listOf(0xFF to 0x7F, 0xFF to sid)
        return listOf(
            Expected(false, 0, listOf(0xFF to (sid + 0x40))),
            Expected(true, 1, negative),
            Expected(true, 2, negative),
        )
    }

    /** ODIS's TP2.0 entries: match anything; negative first (accept 0), then positive (accept 1). */
    val TP20_EXPECTED = listOf(Expected(true, 0, emptyList()), Expected(false, 1, emptyList()))

    /** ODIS's single entry for KWP `82` inside STOPCOMM (01_phase1_all, first `(STOPCOMM)` message). */
    val STOP_EXPECTED = listOf(Expected(false, 0, emptyList()))

    fun build(
        link: Int,
        hcop: Long,
        type: CopType,
        data: ByteArray,
        expected: List<Expected>,
        receiveCycles: Long,
        tempParamFlag: Boolean,
    ): ByteArray {
        val entriesLen = expected.sumOf { 13 + 2 * it.maskPattern.size }
        val msg = ByteArray(HEADER_LEN + data.size + entriesLen)
        msg[0] = VciConnection.CMD_START_PRIMITIVE.toByte()
        msg.putU16(1, link)
        msg.putU32(3, hcop)
        // 7: Time = 0
        // A primitive that carries data (SENDRECV, or STOPCOMM with KWP 82) sends and receives once.
        val sending = data.isNotEmpty()
        msg.putU32(11, if (sending) 1L else 0L) // NumSendCycles
        msg.putU32(15, if (sending) receiveCycles else 0L) // NumReceiveCycles
        msg[19] = if (tempParamFlag) 1 else 0
        msg[20] = type.code.toByte()
        msg.putU32(21, data.size.toLong())
        // 25: 0
        msg.putU32(26, expected.size.toLong())
        data.copyInto(msg, HEADER_LEN)
        var off = HEADER_LEN + data.size
        for (e in expected) {
            msg[off] = if (e.negative) 1 else 0
            msg.putU32(off + 1, e.acceptanceId.toLong())
            msg.putU32(off + 5, e.maskPattern.size.toLong())
            // off + 9: number of unique response IDs = 0 (any)
            off += 13
            for ((mask, pattern) in e.maskPattern) {
                msg[off++] = mask.toByte()
                msg[off++] = pattern.toByte()
            }
        }
        return msg
    }

    fun parseResult(msg: ByteArray): ModuleResponse? {
        if (msg.size < 35) return null
        val length = msg.u32(31).toInt()
        if (35 + length > msg.size) return null
        return ModuleResponse(canId = msg.u32(25), acceptanceId = msg.u32(11), data = msg.copyOfRange(35, 35 + length))
    }

    data class Status(
        val final: Boolean,
        val code: Int,
    )

    fun parseStatus(msg: ByteArray): Status? {
        if (msg.size < 13) return null
        return Status(final = msg.u32(7) == 0xFFFFFFFFL, code = msg.u16(11))
    }
}
