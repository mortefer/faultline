package com.mortefer.faultline.core

/** What a link speaks: UDS on ISO-TP, or the KWP2000/UDS mix of VW TP2.0 modules (FINDINGS 8.3). */
enum class LinkProtocol {
    UDS,
    KWP_TP20,
}

/**
 * What Faultline may send to a car (CLAUDE.md "Safety"). Checked in [ComLink] before anything
 * reaches the socket, so no caller can bypass it.
 *
 * UDS links: session control `10 01` / `10 03`, tester present `3E 00` / `3E 80`, `22` reads,
 * `19 02` / `19 04` / `19 06` DTC reads.
 * TP2.0 links: `22` reads, KWP `1A` (ECU identification), `18` (read DTCs by status),
 * `12` (freeze frame), `21` (read data by local identifier). KWP `82` (stop communication) is sent
 * only by [ComLink.close] as part of STOPCOMM, never through [ComLink.request].
 * The DTC clear (UDS `14 FF FF FF`, KWP `14 FF 00`) only when the caller explicitly passes
 * `allowClear` (a separate, confirmed user action). Everything else, notably `2E` writes, `27`, `28`,
 * `2F`, `31`, `85`, downloads, resets and OBD `04`, is refused.
 */
object SafetyPolicy {
    private val UDS_CLEAR = byteArrayOf(0x14, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
    private val KWP_CLEAR = byteArrayOf(0x14, 0xFF.toByte(), 0x00)

    fun check(
        request: ByteArray,
        protocol: LinkProtocol = LinkProtocol.UDS,
        allowClear: Boolean = false,
    ) {
        if (request.isEmpty()) throw SafetyViolation("empty request")
        val ok =
            when (protocol) {
                LinkProtocol.UDS -> udsAllowed(request, allowClear)
                LinkProtocol.KWP_TP20 -> kwpAllowed(request, allowClear)
            }
        if (!ok) throw SafetyViolation("request ${request.toHex()} is not allowed on a $protocol link")
    }

    private fun udsAllowed(
        request: ByteArray,
        allowClear: Boolean,
    ): Boolean {
        val sub = if (request.size > 1) request.u8(1) else -1
        return when (request.u8(0)) {
            0x10 -> request.size == 2 && sub in setOf(0x01, 0x03)
            0x3E -> request.size == 2 && sub in setOf(0x00, 0x80)
            0x22 -> isDidList(request)
            0x19 -> sub in setOf(0x02, 0x04, 0x06)
            0x14 -> allowClear && request.contentEquals(UDS_CLEAR)
            else -> false
        }
    }

    private fun kwpAllowed(
        request: ByteArray,
        allowClear: Boolean,
    ): Boolean =
        when (request.u8(0)) {
            0x22 -> isDidList(request)
            0x1A -> request.size == 2
            0x18 -> request.size == 4
            0x12 -> request.size in 2..5
            0x21 -> request.size == 2
            0x14 -> allowClear && request.contentEquals(KWP_CLEAR)
            else -> false
        }

    private fun isDidList(request: ByteArray) = request.size >= 3 && (request.size - 1) % 2 == 0
}
