package com.mortefer.faultline.core

/** Which kind of gateway gave the installation list. */
enum class GatewayKind(
    val description: String,
) {
    /** `22 2A 2A/26/28/29` on 0x710/0x77A (e.g. A6 C7, MLB). */
    UDS("UDS gateway 0x710"),

    /** `22 04 A1` on TP2.0 destination 0x1F (e.g. Passat B7, PQ46). */
    TP20("TP2.0 gateway 0x1F"),
}

/** One module of the car: from the gateway's list, or a UDS module that answered but is not listed. */
data class ListedModule(
    val address: Int,
    /** From the VW-wide lookup; null if the address is not in it. */
    val name: String?,
    /** How to reach it; null = not supported yet (never guessed). */
    val transport: Transport?,
    /** Where [transport] came from, for logs. */
    val transportSource: String,
    val hasFault: Boolean,
    val inGatewayList: Boolean,
) {
    val addressHex: String get() = "%02X".format(address)
}

data class ModuleListResult(
    /** Null if no gateway answered: then only UDS modules that answered `3E 00` are listed. */
    val gateway: GatewayKind?,
    /** Why no gateway list was read, if so. */
    val gatewayError: String?,
    val modules: List<ListedModule>,
    /** Response IDs that answered `3E 00`. */
    val responders: Set<Long>,
    /** Responders the lookup cannot map to an address. */
    val unknownResponders: List<Long>,
)

/**
 * The car's modules (FINDINGS 17.3): the list comes **only from the gateway**; [AddressBook.VW] only says how to
 * reach an address and what to call it.
 */
object ModuleList {
    data class GatewayList(
        val kind: GatewayKind,
        /** Merged per address (the UDS list repeats some). */
        val entries: List<GatewayEntry>,
    )

    /** UDS gateway first; if it does not answer, the TP2.0 gateway. Throws if neither gives a list. */
    fun readGateway(session: VciSession): GatewayList {
        val udsError =
            try {
                val entries =
                    session.openLink(AddressBook.GATEWAY_UDS).use { link ->
                        Diagnostics.readGatewayList(link).also { link.request(Uds.DEFAULT_SESSION) }
                    }
                return GatewayList(GatewayKind.UDS, merge(entries))
            } catch (e: VciException) {
                e.message
            }
        val tp20Error =
            try {
                val entries = session.openLink(AddressBook.GATEWAY_TP20).use { Diagnostics.readGatewayListTp20(it) }
                return GatewayList(GatewayKind.TP20, merge(entries))
            } catch (e: VciException) {
                e.message
            }
        throw VciException(
            "no gateway list: ${GatewayKind.UDS.description}: $udsError; ${GatewayKind.TP20.description}: $tp20Error",
        )
    }

    private fun merge(entries: List<GatewayEntry>): List<GatewayEntry> =
        entries
            .groupBy { it.address }
            .map { (_, list) ->
                list.first().copy(
                    installed = list.any { it.installed },
                    hasFault = list.any { it.hasFault },
                    tp20Dest = list.firstNotNullOfOrNull { it.tp20Dest },
                )
            }

    /** Response IDs of the UDS modules that answer a functional `3E 00`. */
    fun udsResponders(session: VciSession): Set<Long> =
        session.openFunctionalLink(ComParams.functionalAll11Bit).use { link ->
            link
                .request(Uds.TESTER_PRESENT)
                .responses
                .map { it.canId }
                .toSet()
        }

    /** Gateway list (if any gateway answers) + functional `3E 00`, resolved against [AddressBook.VW]. */
    fun read(session: VciSession): ModuleListResult {
        var gatewayError: String? = null
        val list =
            try {
                readGateway(session)
            } catch (e: VciException) {
                gatewayError = e.message
                null
            }
        val responders = udsResponders(session)
        val modules = mutableListOf<ListedModule>()
        for (entry in list
            ?.entries
            .orEmpty()
            .filter { it.installed }
            .sortedBy { it.address }) {
            modules += resolve(entry.address, entry.tp20Dest, entry.hasFault, responders, inGatewayList = true)
        }
        // UDS modules that answered but are not in the gateway's list (on the A6: the amplifier 47).
        val listed = modules.map { it.address }.toSet()
        val unknown = mutableListOf<Long>()
        for (id in responders.sorted()) {
            val known = AddressBook.byResponseId(AddressBook.VW, id)
            when {
                known == null -> unknown += id
                known.address !in listed -> modules += resolve(known.address, null, false, responders, false)
            }
        }
        return ModuleListResult(
            gateway = list?.kind,
            gatewayError = gatewayError,
            modules = modules.sortedBy { it.address },
            responders = responders,
            unknownResponders = unknown,
        )
    }

    /**
     * Transport for [address], in this order (FINDINGS 17.3): a UDS lookup entry whose module answered `3E 00`;
     * the gateway's own TP2.0 destination; the lookup's TP2.0 entry. Otherwise none.
     */
    fun resolve(
        address: Int,
        gatewayTp20Dest: Int?,
        hasFault: Boolean,
        responders: Set<Long>,
        inGatewayList: Boolean,
    ): ListedModule {
        val known = AddressBook.byAddress(AddressBook.VW, address)
        val uds = known.firstOrNull { (it.transport as? Transport.IsoTp)?.responseId in responders }
        val tp20 = known.firstOrNull { it.transport is Transport.Tp20 }
        val (transport, source) =
            when {
                uds != null -> uds.transport to "answered 3E 00"
                gatewayTp20Dest != null -> Transport.Tp20(gatewayTp20Dest) to "gateway list"
                tp20 != null -> tp20.transport to "lookup (${tp20.evidence})"
                known.isEmpty() -> null to "not in lookup"
                else -> null to "UDS module did not answer 3E 00"
            }
        return ListedModule(
            address = address,
            name = AddressBook.name(address),
            transport = transport,
            transportSource = source,
            hasFault = hasFault,
            inGatewayList = inGatewayList,
        )
    }
}
