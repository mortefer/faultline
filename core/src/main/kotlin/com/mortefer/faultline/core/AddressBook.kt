package com.mortefer.faultline.core

/** How to reach a module. */
sealed interface Transport {
    /** UDS on ISO-TP. [idType] as in the ComParam ID table: 0x0005 11-bit, 0x0007 29-bit, `<ext>0D` extended. */
    data class IsoTp(
        val requestId: Long,
        val responseId: Long,
        val idType: Int = ComParams.ID_11BIT,
    ) : Transport {
        val is11Bit: Boolean get() = idType == ComParams.ID_11BIT

        override fun toString() =
            if (is11Bit) {
                "%03X/%03X".format(
                    requestId,
                    responseId,
                )
            } else {
                "%X/%X (%04x)".format(requestId, responseId, idType)
            }
    }

    /** VW TP2.0; the VNCI opens the channel to [dest]. */
    data class Tp20(
        val dest: Int,
    ) : Transport {
        override fun toString() = "TP2.0 %02X".format(dest)
    }
}

enum class Evidence {
    /** From ODIS's own log of this platform (FINDINGS 10.1). */
    ODIS_LOG,

    /** Seen working in a capture of the test car, with the module's own identification. */
    CAPTURED,

    /** J-number / name match only; to be confirmed. */
    INFERRED,
}

data class KnownModule(
    /** Diagnostic address as ODIS and the gateway list use it, e.g. 0x17. */
    val address: Int,
    val name: String,
    val transport: Transport,
    val evidence: Evidence,
) {
    val addressHex: String get() = "%02X".format(address)
}

/**
 * VW-wide lookup: diagnostic address ↔ transport (FINDINGS 17.3). **Not** a list of a car's modules: which
 * modules a car has comes only from its gateway. This only says how to reach an address and what to call it,
 * and it grows as more cars are seen. Several entries per address are normal (the A6's 42 is TP2.0, the
 * Passat's is UDS); the caller picks the one the car answers on.
 *
 * Sources: UDS entries from ODIS's MLB address book (engine.log, FINDINGS 10.1), only the facts (address,
 * CAN IDs), names are our own short descriptions; TP2.0 entries from the A6's captures (FINDINGS 8.2/8.3);
 * Passat B7 (PQ46) entries from `02_passat_b7` (FINDINGS 17.2).
 */
object AddressBook {
    val VW: List<KnownModule> by lazy { mlbUds() + pq46Uds() + mlbTp20() + pq46Tp20() }

    fun byResponseId(
        table: List<KnownModule>,
        responseId: Long,
    ): KnownModule? = table.firstOrNull { (it.transport as? Transport.IsoTp)?.responseId == responseId }

    fun byAddress(
        table: List<KnownModule>,
        address: Int,
    ): List<KnownModule> = table.filter { it.address == address }

    /** Every address the lookup has a name for (the first entry's name). */
    fun name(address: Int): String? = VW.firstOrNull { it.address == address }?.name

    private fun uds(
        address: Int,
        request: Long,
        response: Long,
        name: String,
        idType: Int = ComParams.ID_11BIT,
        evidence: Evidence = Evidence.ODIS_LOG,
    ) = KnownModule(address, name, Transport.IsoTp(request, response, idType), evidence)

    /** Passat B7 UDS modules not already covered by the MLB entries (same IDs there: 01, 08, 10, 17, 55). */
    private fun pq46Uds() =
        listOf(
            uds(0x16, 0x70C, 0x776, "Steering column electronics", evidence = Evidence.CAPTURED),
            uds(0x42, 0x74A, 0x7B4, "Door, driver", evidence = Evidence.CAPTURED),
            uds(0x52, 0x74B, 0x7B5, "Door, passenger", evidence = Evidence.CAPTURED),
            uds(0x56, 0x76C, 0x7D6, "Radio", evidence = Evidence.CAPTURED),
        )

    /** Passat B7 TP2.0 modules (destinations also in its gateway's `22 04 A1` list); 09 and 46 as on the A6. */
    private fun pq46Tp20() =
        listOf(
            KnownModule(0x02, "Transmission", Transport.Tp20(0x02), Evidence.CAPTURED),
            KnownModule(0x03, "Brakes / ESP", Transport.Tp20(0x03), Evidence.CAPTURED),
            KnownModule(0x15, "Airbag", Transport.Tp20(0x05), Evidence.CAPTURED),
            KnownModule(0x44, "Power steering", Transport.Tp20(0x09), Evidence.CAPTURED),
            KnownModule(0x25, "Immobilizer", Transport.Tp20(0x14), Evidence.CAPTURED),
            KnownModule(0x53, "Parking brake", Transport.Tp20(0x19), Evidence.CAPTURED),
            KnownModule(0x19, "Gateway", Transport.Tp20(0x1F), Evidence.CAPTURED),
            KnownModule(0x4F, "Central electrics 2", Transport.Tp20(0x28), Evidence.CAPTURED),
            KnownModule(0x61, "Battery regulation", Transport.Tp20(0x33), Evidence.CAPTURED),
            KnownModule(0x69, "Trailer", Transport.Tp20(0x43), Evidence.CAPTURED),
        )

    /** UDS gateway (0x710) and TP2.0 gateway (0x1F), in the order they are tried. */
    val GATEWAY_UDS = Transport.IsoTp(0x710, 0x77A)
    val GATEWAY_TP20 = Transport.Tp20(0x1F)

    private fun mlbUds() =
        listOf(
            uds(0x01, 0x7E0, 0x7E8, "Engine"),
            uds(0x02, 0x7E1, 0x7E9, "Transmission"),
            uds(0x03, 0x713, 0x77D, "Brakes / ESP"),
            uds(0x08, 0x746, 0x7B0, "Climate control"),
            uds(0x0A, 0x728, 0x792, "LED headlight power module, left", 0x6B0D),
            uds(0x0B, 0x728, 0x792, "LED headlight power module, right", 0x6C0D),
            uds(0x0E, 0x770, 0x7DA, "Media player 1"),
            uds(0x10, 0x70A, 0x774, "Parking assistance 2"),
            uds(0x13, 0x757, 0x7C1, "Adaptive cruise control"),
            uds(0x15, 0x715, 0x77F, "Airbag"),
            uds(0x17, 0x714, 0x77E, "Instruments"),
            uds(0x19, 0x710, 0x77A, "Gateway"),
            uds(0x22, 0x71D, 0x787, "All-wheel drive"),
            uds(0x28, 0x71A, 0x784, "Rear climate control"),
            uds(0x34, 0x755, 0x7BF, "Air suspension / ride control"),
            uds(0x3B, 0x721, 0x78B, "Sensor electronics"),
            uds(0x3C, 0x74E, 0x7B8, "Lane change assist"),
            uds(0x3D, 0x72C, 0x796, "Special functions"),
            uds(0x40, 0x719, 0x783, "A/C compressor"),
            uds(0x44, 0x712, 0x77C, "Power steering"),
            uds(0x47, 0x76F, 0x7D9, "Sound system"),
            uds(0x4E, 0x17FC00A7, 0x17FE00A7, "Rear control panel, right", ComParams.ID_29BIT),
            uds(0x51, 0x7E6, 0x7EE, "Electric drive motor"),
            uds(0x53, 0x752, 0x7BC, "Parking brake"),
            uds(0x55, 0x754, 0x7BE, "Headlight range / cornering light"),
            uds(0x57, 0x76D, 0x7D7, "TV tuner"),
            uds(0x5D, 0x17FC165D, 0x17FE165D, "A/C compressor (sub)", ComParams.ID_29BIT),
            uds(0x5E, 0x17FC00A8, 0x17FE00A8, "Rear control panel, left", ComParams.ID_29BIT),
            uds(0x5F, 0x773, 0x7DD, "Infotainment (MMI)"),
            uds(0x65, 0x70B, 0x775, "Tyre pressure monitoring"),
            uds(0x69, 0x747, 0x7B1, "Trailer"),
            uds(0x6C, 0x769, 0x7D3, "Rear view camera"),
            uds(0x6D, 0x723, 0x78D, "Tailgate"),
            uds(0x75, 0x767, 0x7D1, "Telematics / emergency call"),
            uds(0x82, 0x71B, 0x785, "Head-up display"),
            uds(0x84, 0x727, 0x791, "Night vision"),
            uds(0x85, 0x726, 0x790, "Front camera"),
            uds(0x88, 0x735, 0x79F, "Multi-contour seat, driver"),
            uds(0x89, 0x736, 0x7A0, "Multi-contour seat, passenger"),
            uds(0x8A, 0x737, 0x7A1, "Multi-contour seat, rear driver side"),
            uds(0x8B, 0x756, 0x7C0, "Adaptive cruise control 2"),
            uds(0x8C, 0x7E5, 0x7ED, "Battery energy control"),
            uds(0x8D, 0x738, 0x7A2, "Multi-contour seat, rear passenger side"),
            uds(0x8E, 0x758, 0x7C2, "Image processing (top view)"),
            uds(0x8F, 0x75E, 0x7C8, "Belt tensioner, front left"),
            uds(0x90, 0x75F, 0x7C9, "Belt tensioner, front right"),
            uds(0x99, 0x17FC1699, 0x17FE1699, "Rear display 3", ComParams.ID_29BIT),
            uds(0x9A, 0x17FC169A, 0x17FE169A, "Rear display 4", ComParams.ID_29BIT),
            uds(0xA7, 0x749, 0x7B3, "Infotainment interface"),
            uds(0xA9, 0x71C, 0x786, "Sound actuator (structure-borne)"),
            uds(0xAC, 0x72A, 0x794, "AdBlue / reductant control"),
            uds(0xBA, 0x72E, 0x798, "Active engine mounts"),
            uds(0xC0, 0x764, 0x7CE, "Exterior sound actuator"),
            uds(0xC5, 0x742, 0x7AC, "Thermal management"),
            uds(0xC6, 0x744, 0x7AE, "Battery charger"),
            uds(0xD0, 0x17FC16D0, 0x17FE16D0, "High-voltage battery junction box", ComParams.ID_29BIT),
        ) +
            (1..8).map { n ->
                uds(0xD0 + n, 0x17FC16D0L + n, 0x17FE16D0L + n, "Battery cell module $n", ComParams.ID_29BIT)
            }

    private fun mlbTp20() =
        listOf(
            KnownModule(0x36, "Driver seat (memory)", Transport.Tp20(0x26), Evidence.CAPTURED),
            KnownModule(0x09, "Central electrics (BCM 1)", Transport.Tp20(0x20), Evidence.CAPTURED),
            KnownModule(0x46, "Comfort system (BCM 2)", Transport.Tp20(0x21), Evidence.CAPTURED),
            KnownModule(0x42, "Door, driver", Transport.Tp20(0x22), Evidence.CAPTURED),
            KnownModule(0x52, "Door, passenger", Transport.Tp20(0x23), Evidence.CAPTURED),
            KnownModule(0x62, "Door, rear left", Transport.Tp20(0x24), Evidence.CAPTURED),
            KnownModule(0x72, "Door, rear right", Transport.Tp20(0x25), Evidence.CAPTURED),
            KnownModule(0x16, "Steering column electronics", Transport.Tp20(0x2A), Evidence.CAPTURED),
            KnownModule(0x20, "High beam assist", Transport.Tp20(0x16), Evidence.CAPTURED),
            // ODIS opened TP2.0 0x31 too and logged BV_KessyKWP2000CAN20; the app read 05 there on 2026-12-01
            // (FINDINGS 14): answers as J393 "BCM2 2.0", Kessy inside the comfort module.
            KnownModule(0x05, "Access / start authorisation (Kessy)", Transport.Tp20(0x31), Evidence.CAPTURED),
        )
}
