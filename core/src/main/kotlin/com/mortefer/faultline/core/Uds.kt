package com.mortefer.faultline.core

/** UDS constants and helpers used by the client (docs/PROTOCOL.md section 7). */
object Uds {
    val EXTENDED_SESSION = byteArrayOf(0x10, 0x03)
    val DEFAULT_SESSION = byteArrayOf(0x10, 0x01)
    val TESTER_PRESENT = byteArrayOf(0x3E, 0x00)

    /** Identification DIDs in the order ODIS reads them from module 17 (FINDINGS 7.5). */
    val IDENT_DIDS =
        listOf(
            0xF187,
            0xF189,
            0xF191,
            0xF1A3,
            0xF19E,
            0xF1A2,
            0xF1A0,
            0xF1A1,
            0xF1AA,
            0xF1DF,
            0xF197,
            0xF17C,
            0xF18C,
            0xF1AB,
            0xF1A4,
            0xF1E0,
            0x0600,
            0xF1A5,
            0xF17B,
            0x0606,
        )

    val DID_NAMES =
        mapOf(
            0xF17B to "date of last coding?",
            0xF17C to "FAZIT ID",
            0xF187 to "VW spare part number",
            0xF189 to "VW application SW version",
            0xF18C to "ECU serial number",
            0xF190 to "VIN",
            0xF191 to "VW ECU HW number",
            0xF197 to "system name",
            0xF19E to "ASAM ODX file ID",
            0xF1A2 to "ASAM ODX file version",
            0xF1A3 to "VW ECU HW version",
            0xF1AA to "component (J number)",
            0x0600 to "coding",
            0x2A2F to "own diagnostic address",
        )

    private val NRC_NAMES =
        mapOf(
            0x10 to "generalReject",
            0x11 to "serviceNotSupported",
            0x12 to "subFunctionNotSupported",
            0x13 to "incorrectMessageLength",
            0x22 to "conditionsNotCorrect",
            0x31 to "requestOutOfRange",
            0x33 to "securityAccessDenied",
            0x78 to "responsePending",
            0x7E to "subFunctionNotSupportedInActiveSession",
            0x7F to "serviceNotSupportedInActiveSession",
        )

    fun readDid(did: Int) = byteArrayOf(0x22, (did ushr 8).toByte(), did.toByte())

    fun nrcName(nrc: Int) = NRC_NAMES[nrc] ?: "0x%02x".format(nrc)

    /** Data of a positive `62 <did> <data>` response to [did], or null. */
    fun didData(
        response: ModuleResponse,
        did: Int,
    ): ByteArray? {
        val d = response.data
        if (d.size < 3 || d.u8(0) != 0x62 || d.u16(1) != did) return null
        return d.copyOfRange(3, d.size)
    }

    /** Human-readable value: ASCII when printable, hex otherwise. */
    fun format(data: ByteArray) = data.asciiOrNull()?.let { "\"$it\"" } ?: data.toHex()

    /** VW physical response ID for an 11-bit request ID (FINDINGS 9.1; engine/gearbox use OBD pairs). */
    fun responseIdFor(requestId: Int): Int =
        when (requestId) {
            in 0x7E0..0x7E7 -> requestId + 0x08
            else -> requestId + 0x6A
        }

    fun requestIdFor(responseId: Int): Int =
        when (responseId) {
            in 0x7E8..0x7EF -> responseId - 0x08
            else -> responseId - 0x6A
        }
}
