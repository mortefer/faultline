package com.mortefer.faultline.core

/** Whether the fault is there right now, the same meaning for UDS and KWP modules. */
enum class DtcState(
    val label: String,
) {
    /** Failing at the time of the request. */
    ACTIVE("Active"),

    /** KWP: comes and goes ("maturing / intermittent"). */
    INTERMITTENT("Intermittent"),

    /** UDS: seen in this or the last cycle, not yet confirmed. */
    PENDING("Pending"),

    /** In memory, not failing now (e.g. the seat's 03332 after running the seat through its range). */
    STORED("Stored"),
}

/**
 * One stored fault code.
 *
 * UDS modules report 3-byte codes with an ISO 14229 status byte; TP2.0 (KWP2000) modules report
 * 2-byte codes with a KWP status byte. Descriptions are not part of the project; the app can look
 * codes up in the owner's local table by [lookupKeys].
 */
data class Dtc(
    val protocol: LinkProtocol,
    /** 24-bit (UDS) or 16-bit (KWP) code. */
    val code: Int,
    val status: Int,
) {
    /** `00 06 13` for UDS, `08 2F` for KWP. */
    val codeHex: String
        get() =
            when (protocol) {
                LinkProtocol.UDS -> "%02X %02X %02X".format(code ushr 16, (code ushr 8) and 0xFF, code and 0xFF)
                LinkProtocol.KWP_TP20 -> "%02X %02X".format(code ushr 8, code and 0xFF)
            }

    /** VAG-style decimal number of a KWP code (5 digits, e.g. 02095), as tools traditionally show them. */
    val kwpDecimal: String? get() = if (protocol == LinkProtocol.KWP_TP20) "%05d".format(code) else null

    /**
     * UDS: VAG's fault number, the three bytes read as **one** number, 6 digits: `00 06 13` → 001555
     * ("Check Software Version Management", VCDS "1555 … B201A 00"; FINDINGS 16). VAG numbers have a zero top
     * byte; null when it is not zero (then the code is taken to be SAE J2012 format, see [saeCode]).
     */
    val vagNumber: String?
        get() = if (protocol == LinkProtocol.UDS && code ushr 16 == 0) "%06d".format(code) else null

    /**
     * UDS: the code in SAE J2012 form (top two bits pick P/C/B/U, the other 14 bits are the 4 hex digits).
     * - VAG number ([vagNumber] set): the lower two bytes, `00 06 01` → P0601. Only right where VAG numbers follow
     *   SAE (engine and gearbox: "P0601 / 001537"); elsewhere the real letter code comes from VAG's data and cannot
     *   be worked out (001555 is B201A, not P0613). Use [saeCodeIn].
     * - Otherwise: the first two bytes, the third is the failure type ([displayCode] shows both).
     */
    val saeCode: String?
        get() {
            if (protocol != LinkProtocol.UDS) return null
            val bits = if (vagNumber != null) code and 0xFFFF else code ushr 8
            return "%c%04X".format("PCBU"[bits ushr 14], bits and 0x3FFF)
        }

    /** [saeCode] where it is meaningful for a module at [address] (engine/gearbox, or an SAE-format code). */
    fun saeCodeIn(address: String?): String? =
        saeCode?.takeIf { vagNumber == null || address?.uppercase() in SAE_ADDRESSES }

    /** The number shown first: `02095` (KWP), `001555` (UDS, VAG number) or `P0601 13` (UDS, SAE format). */
    val displayCode: String
        get() = kwpDecimal ?: vagNumber ?: "%s %02X".format(saeCode, code and 0xFF)

    /** Keys under which fault-code tables list this code: KWP decimal; UDS VAG number and, where valid, SAE code. */
    fun lookupKeys(address: String?): List<String> = listOfNotNull(kwpDecimal, vagNumber, saeCodeIn(address))

    /**
     * Active / stored, from the status byte:
     * - UDS (ISO 14229-1): bit 0 testFailed → active; else bit 3 confirmed → stored; else bit 2 → pending.
     * - KWP (ISO 14230-3 statusOfDTC): bits 5–6 storage state: `11` present now, `10` intermittent,
     *   `01` stored / not present now. Confirmed on the A6's seat (FINDINGS 15): 03332 went `65` → `25` when the
     *   seat was run through its range; 02095 (Component Protection, still active) stays `60`.
     */
    val state: DtcState
        get() =
            when (protocol) {
                LinkProtocol.UDS -> {
                    when {
                        status and 0x01 != 0 -> DtcState.ACTIVE
                        status and 0x08 != 0 -> DtcState.STORED
                        status and 0x04 != 0 -> DtcState.PENDING
                        else -> DtcState.STORED
                    }
                }

                LinkProtocol.KWP_TP20 -> {
                    when ((status ushr 5) and 0x03) {
                        0x03 -> DtcState.ACTIVE
                        0x02 -> DtcState.INTERMITTENT
                        else -> DtcState.STORED
                    }
                }
            }

    /**
     * KWP: the fault type ("symptom", bits 0–4; VW's numbering, texts unknown). Whether bit 4 belongs to it or
     * means "test not complete" (ISO 14230-3) is not confirmed; values seen so far: 0, 4, 5, 8, 9, 11 and 12.
     */
    val kwpFaultType: Int? get() = if (protocol == LinkProtocol.KWP_TP20) status and 0x1F else null

    /** Text of [kwpFaultType] when confirmed (see [KWP_FAULT_TYPES]); null otherwise. */
    val kwpFaultTypeText: String? get() = kwpFaultType?.let { KWP_FAULT_TYPES[it] }

    /** Warning lamp requested (bit 7 in both UDS and KWP). */
    val warningLamp: Boolean get() = status and 0x80 != 0

    /**
     * Readable status details besides [state]: UDS ISO 14229-1 bit names; KWP fault type and warning lamp.
     */
    val statusFlags: List<String>
        get() =
            when (protocol) {
                LinkProtocol.UDS -> {
                    UDS_STATUS_BITS.filterIndexed { bit, _ -> status and (1 shl bit) != 0 }
                }

                LinkProtocol.KWP_TP20 -> {
                    listOfNotNull(
                        "fault type %02d".format(kwpFaultType) + (kwpFaultTypeText?.let { " ($it)" } ?: ""),
                        if (warningLamp) "warning lamp" else null,
                    )
                }
            }

    override fun toString(): String {
        val flags = if (statusFlags.isEmpty()) "" else " " + statusFlags.joinToString(", ")
        return "$displayCode ($codeHex)  ${state.label}, status %02X$flags".format(status)
    }

    companion object {
        /** Modules whose VAG fault numbers follow SAE J2012 (engine 01, gearbox 02); see [saeCode]. */
        val SAE_ADDRESSES = setOf("01", "02")

        /**
         * KWP fault type number -> text, our own wording. Types 0-15 from a list the owner supplied and approved
         * for the repo (2026-12-01); the ones seen on a real car are noted in FINDINGS 15.
         */
        val KWP_FAULT_TYPES =
            mapOf(
                0 to "No further detail",
                1 to "Above the upper limit",
                2 to "Below the lower limit",
                3 to "Mechanical fault",
                4 to "No signal or communication",
                5 to "Basic setting or adaptation missing or wrong",
                6 to "Short circuit to battery positive",
                7 to "Short circuit to ground",
                8 to "Signal not plausible",
                9 to "Open circuit or short to ground",
                10 to "Open circuit or short to battery positive",
                11 to "Open circuit",
                12 to "Electrical fault in the circuit",
                13 to "Check the module's fault memory",
                14 to "Component faulty",
                15 to "Cannot be tested at the moment",
            )

        private val UDS_STATUS_BITS =
            listOf(
                "testFailed",
                "testFailedThisOperationCycle",
                "pending",
                "confirmed",
                "testNotCompletedSinceLastClear",
                "testFailedSinceLastClear",
                "testNotCompletedThisOperationCycle",
                "warningIndicatorRequested",
            )

        /** Parses `59 02 <availability mask> {DTC 3 B, status 1 B}…`; null if not such a response. */
        fun parseUds(data: ByteArray): List<Dtc>? {
            if (data.size < 3 || data.u8(0) != 0x59 || data.u8(1) != 0x02 || (data.size - 3) % 4 != 0) return null
            return (3 until data.size step 4).map { i ->
                Dtc(LinkProtocol.UDS, (data.u16(i) shl 8) or data.u8(i + 2), data.u8(i + 3))
            }
        }

        /** Parses KWP `58 <count> {DTC 2 B, status 1 B}…`; null if not such a response. */
        fun parseKwp(data: ByteArray): List<Dtc>? {
            if (data.size < 2 || data.u8(0) != 0x58) return null
            val count = data.u8(1)
            if (data.size < 2 + 3 * count) return null
            return (0 until count).map { k ->
                val i = 2 + 3 * k
                Dtc(LinkProtocol.KWP_TP20, data.u16(i), data.u8(i + 2))
            }
        }
    }
}
