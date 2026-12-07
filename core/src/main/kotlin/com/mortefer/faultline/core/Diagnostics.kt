package com.mortefer.faultline.core

/** Result of one data read: [data] on success, else [nrc] (negative response) or no response. */
data class DidValue(
    val did: Int,
    val data: ByteArray?,
    val nrc: Int?,
) {
    val text: String
        get() =
            when {
                data != null -> Uds.format(data)
                nrc != null -> "negative: ${Uds.nrcName(nrc)}"
                else -> "no response"
            }

    override fun equals(other: Any?) =
        other is DidValue && did == other.did && nrc == other.nrc && data.contentEquals(other.data)

    override fun hashCode() = 31 * did + (data?.contentHashCode() ?: 0)
}

/** Faults of one module, plus anything that went wrong reading them. */
data class DtcReport(
    val dtcs: List<Dtc>,
    val problems: List<String>,
)

/** One entry of the gateway's installation list (UDS: FINDINGS 7.5a; TP2.0: FINDINGS 17.2). */
data class GatewayEntry(
    val address: Int,
    val installed: Boolean,
    val hasFault: Boolean,
    /** UDS `22 2A 29` byte / TP2.0 list byte 4: probably the bus segment (FINDINGS 9, 17.2). */
    val segment: Int?,
    /** TP2.0 destination the gateway gives for this address (TP2.0 gateways only; null if none or `00`). */
    val tp20Dest: Int? = null,
)

/** Result of a DTC clear: [accepted] only on a positive response. */
data class ClearResult(
    val accepted: Boolean,
    val detail: String,
)

/** Diagnostic operations on an open [ComLink]. All reads, except [clearDtcs]. */
object Diagnostics {
    /** Above this battery voltage the alternator is charging, so the engine is probably running. */
    const val ENGINE_RUNNING_MILLIVOLTS = 13_500L

    /**
     * Reasons not to clear faults now (CLAUDE.md: ignition on, engine off). The VNCI cannot see engine
     * state, so a charging voltage is taken as "engine running"; callers may let the user override that
     * one, never the ignition check.
     */
    data class ClearPreconditions(
        val ignitionOn: Boolean,
        val batteryMillivolts: Long,
    ) {
        val engineProbablyRunning: Boolean get() = batteryMillivolts > ENGINE_RUNNING_MILLIVOLTS
    }

    fun clearPreconditions(session: VciSession) = ClearPreconditions(session.ignitionOn(), session.batteryMillivolts())

    /**
     * Clears the module's fault memory **once**: UDS `14 FF FF FF`, KWP `14 FF 00` (what ODIS sends;
     * ODIS cleared 5F in the default session, FINDINGS 12). Never retried: if the answer is lost, the
     * caller reads the faults again to see what happened.
     */
    fun clearDtcs(link: ComLink): ClearResult {
        val request =
            when (link.protocol) {
                LinkProtocol.UDS -> byteArrayOf(0x14, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
                LinkProtocol.KWP_TP20 -> byteArrayOf(0x14, 0xFF.toByte(), 0x00)
            }
        val outcome = link.request(request, allowClear = true)
        val response =
            outcome.responses.firstOrNull()
                ?: return ClearResult(
                    false,
                    "no answer (${if (outcome.timedOut) "timed out" else "errors ${outcome.errorCodes}"})",
                )
        return when {
            response.negative -> ClearResult(false, "refused: ${Uds.nrcName(response.nrc ?: 0)}")
            response.data.u8(0) == 0x54 -> ClearResult(true, "accepted (${response.data.toHex()})")
            else -> ClearResult(false, "unexpected answer ${response.data.toHex()}")
        }
    }

    /**
     * TP2.0 identification the way ODIS reads it (FINDINGS 13; 01_phase1_all timeline lines 1384–1456): first
     * these six in **one** request, `22 F1 87 F1 89 F1 91 F1 A3 F1 A5 F1 DF` → one `62` with all of them …
     */
    val TP20_BATCH_DIDS = listOf(0xF187, 0xF189, 0xF191, 0xF1A3, 0xF1A5, 0xF1DF)

    /** … then these one per request. */
    val TP20_SINGLE_DIDS = listOf(0xF197, 0xF1AA, 0xF18C, 0xF17C, 0x0600)

    /** Data lengths of the batched DIDs as the A6's TP2.0 modules answer them (used to split the answer). */
    private val TP20_BATCH_LENGTHS =
        mapOf(
            0xF187 to 11,
            0xF189 to 4,
            0xF191 to 11,
            0xF1A3 to 3,
            0xF1A5 to 6,
            0xF1DF to 1,
        )

    fun readDid(
        link: ComLink,
        did: Int,
    ): DidValue {
        val response = link.request(Uds.readDid(did)).responses.firstOrNull() ?: return DidValue(did, null, null)
        if (response.negative) return DidValue(did, null, response.nrc)
        return DidValue(did, Uds.didData(response, did) ?: response.data, null)
    }

    /**
     * Identification: UDS one DID per request. TP2.0: the batched `22` like ODIS ([TP20_BATCH_DIDS]); if the module
     * refuses it, KWP `1A 9B/91/86` ([readKwpIdent], the Passat's TP2.0 modules, FINDINGS 17.4); if that is refused
     * too, the DIDs one by one.
     */
    fun readIdent(link: ComLink): List<DidValue> =
        when (link.protocol) {
            LinkProtocol.UDS -> {
                Uds.IDENT_DIDS.map { readDid(link, it) }
            }

            LinkProtocol.KWP_TP20 -> {
                readTp20Batch(link)?.let { it + TP20_SINGLE_DIDS.map { did -> readDid(link, did) } }
                    ?: readKwpIdent(link).ifEmpty { (TP20_BATCH_DIDS + TP20_SINGLE_DIDS).map { readDid(link, it) } }
            }
        }

    /** The batched request; null if the module refuses it (negative answer). */
    private fun readTp20Batch(link: ComLink): List<DidValue>? {
        val request = byteArrayOf(0x22) + TP20_BATCH_DIDS.flatMap { listOf((it ushr 8).toByte(), it.toByte()) }
        val response =
            link.request(request).responses.firstOrNull() ?: return TP20_BATCH_DIDS.map { DidValue(it, null, null) }
        if (response.negative) return null
        if (response.data.isEmpty() || response.data.u8(0) != 0x62) {
            return TP20_BATCH_DIDS.map { DidValue(it, null, null) }
        }
        return splitDids(response.data.copyOfRange(1, response.data.size))
    }

    /** Pseudo-DIDs for KWP identification fields that have no UDS DID (above 0xFFFF, so they never clash). */
    const val KWP_9B_OTHER = 0x1A9B00
    const val KWP_9B_SUBSYSTEM = 0x1A9B01
    const val KWP_91_OTHER = 0x1A9100

    /**
     * KWP `1A 9B`, then `1A 91` and `1A 86`, as ODIS reads the Passat's TP2.0 modules (FINDINGS 17.4). Fields are
     * returned under the UDS DID of the same meaning where there is one, so they are shown like UDS identification.
     * Empty if the module refuses `1A 9B`.
     */
    fun readKwpIdent(link: ComLink): List<DidValue> {
        val main = kwpIdent(link, 0x9B) ?: return emptyList()
        return parseKwp9B(main) +
            kwpIdent(link, 0x91)?.let(::parseKwp91).orEmpty() +
            kwpIdent(link, 0x86)?.let(::parseKwp86).orEmpty()
    }

    /** `1A <option>` → the data after `5A <option>`; null on a negative or unexpected answer. */
    private fun kwpIdent(
        link: ComLink,
        option: Int,
    ): ByteArray? {
        val r = link.request(byteArrayOf(0x1A, option.toByte())).responses.firstOrNull() ?: return null
        if (r.negative || r.data.size < 2 || r.data.u8(0) != 0x5A || r.data.u8(1) != option) return null
        return r.data.copyOfRange(2, r.data.size)
    }

    /**
     * `5A 9B`: part number (12), software version (4; top bit of the first character set on some modules), 10 bytes
     * not decoded (coding / workshop data?), component text (20); then optional subsystems, each `9B` + the same 46.
     */
    internal fun parseKwp9B(data: ByteArray): List<DidValue> {
        if (data.size < KWP_9B_ENTRY) return listOf(DidValue(KWP_9B_OTHER, data, null))
        val out =
            mutableListOf(
                DidValue(0xF187, data.copyOfRange(0, 12), null),
                DidValue(0xF189, kwpSoftwareVersion(data, 12), null),
                DidValue(0xF197, data.copyOfRange(26, 46), null),
                DidValue(KWP_9B_OTHER, data.copyOfRange(16, 26), null),
            )
        var pos = KWP_9B_ENTRY
        var n = 0
        while (pos + 1 + KWP_9B_ENTRY <= data.size && data.u8(pos) == 0x9B) {
            val s = pos + 1
            val text =
                listOf(
                    data.copyOfRange(s, s + 12),
                    data.copyOfRange(s + 26, s + 46),
                    kwpSoftwareVersion(data, s + 12),
                ).mapNotNull { it.asciiOrNull()?.trim() }.joinToString(" ")
            out += DidValue(KWP_9B_SUBSYSTEM + n++, text.toByteArray(), null)
            pos = s + KWP_9B_ENTRY
        }
        return out
    }

    private fun kwpSoftwareVersion(
        data: ByteArray,
        at: Int,
    ) = data.copyOfRange(at, at + 4).also { it[0] = (it[0].toInt() and 0x7F).toByte() }

    /** `5A 91`: fields `<length incl. itself><text>` up to `FF`: hardware part number, hardware version, one more. */
    internal fun parseKwp91(data: ByteArray): List<DidValue> {
        val fields = mutableListOf<ByteArray>()
        var pos = 0
        while (pos < data.size && data.u8(pos) != 0xFF && data.u8(pos) > 0 && pos + data.u8(pos) <= data.size) {
            fields += data.copyOfRange(pos + 1, pos + data.u8(pos))
            pos += data.u8(pos)
        }
        if (fields.isEmpty()) return listOf(DidValue(KWP_91_OTHER, data, null))
        return listOfNotNull(
            DidValue(0xF191, fields[0], null),
            fields.getOrNull(1)?.let { DidValue(0xF1A3, it, null) },
            fields.drop(2).takeIf { it.isNotEmpty() }?.let { rest ->
                DidValue(KWP_91_OTHER, rest.reduce { a, b -> a + " / ".toByteArray() + b }, null)
            },
        )
    }

    /** `5A 86`: `<length incl. itself><serial number>`, then the FAZIT text up to `FF`. */
    internal fun parseKwp86(data: ByteArray): List<DidValue> {
        val n = data.firstOrNull()?.toInt()?.and(0xFF) ?: return emptyList()
        if (n < 2 || n > data.size) return listOf(DidValue(0xF18C, data, null))
        val end = (n until data.size).firstOrNull { data.u8(it) == 0xFF } ?: data.size
        return listOf(
            DidValue(0xF18C, data.copyOfRange(1, n), null),
            DidValue(0xF17C, data.copyOfRange(n, end), null),
        )
    }

    private const val KWP_9B_ENTRY = 46

    /**
     * `<DID><data>[<DID><data>…]` → one value per DID. Splits only where the known length is followed by
     * another batched DID; otherwise the rest stays with the current DID (shown as is, nothing guessed).
     */
    internal fun splitDids(body: ByteArray): List<DidValue> {
        val out = mutableListOf<DidValue>()
        var pos = 0
        while (body.size - pos >= 3) {
            val did = body.u16(pos)
            val start = pos + 2
            val n = TP20_BATCH_LENGTHS[did]
            val next = n?.let { start + it }
            if (n == null || next == null || next + 2 > body.size || body.u16(next) !in TP20_BATCH_LENGTHS) {
                out += DidValue(did, body.copyOfRange(start, body.size), null)
                break
            }
            out += DidValue(did, body.copyOfRange(start, next), null)
            pos = next
        }
        return out
    }

    /**
     * Reads stored faults. UDS: `19 02 04` and `19 02 08` like ODIS (pending, confirmed), merged per code.
     * TP2.0: KWP `18 02 FF 00`.
     */
    fun readDtcs(link: ComLink): DtcReport {
        val problems = mutableListOf<String>()
        val requests =
            when (link.protocol) {
                LinkProtocol.UDS -> listOf(byteArrayOf(0x19, 0x02, 0x04), byteArrayOf(0x19, 0x02, 0x08))
                LinkProtocol.KWP_TP20 -> listOf(byteArrayOf(0x18, 0x02, 0xFF.toByte(), 0x00))
            }
        val byCode = linkedMapOf<Int, Dtc>()
        for (request in requests) {
            val outcome = link.request(request)
            val response = outcome.responses.firstOrNull()
            when {
                response == null -> {
                    problems += "${request.toHex()}: no response ${outcome.errorCodes.map { "0x%04x".format(it) }}"
                }

                response.negative -> {
                    problems += "${request.toHex()}: negative ${Uds.nrcName(response.nrc ?: 0)}"
                }

                else -> {
                    val parsed =
                        if (link.protocol ==
                            LinkProtocol.UDS
                        ) {
                            Dtc.parseUds(response.data)
                        } else {
                            Dtc.parseKwp(response.data)
                        }
                    if (parsed == null) {
                        problems += "${request.toHex()}: unexpected response ${response.data.toHex()}"
                    } else {
                        parsed.forEach { d ->
                            byCode.merge(d.code, d) { a, b -> a.copy(status = a.status or b.status) }
                        }
                    }
                }
            }
        }
        return DtcReport(byCode.values.toList(), problems)
    }

    /**
     * Gateway installation list: `22 2A 2A` (addresses), `22 2A 26` (installed bits), `22 2A 28`
     * (has-fault bits), `22 2A 29` (segment). ODIS reads these in the extended session; we try the
     * default session first and switch only if the gateway refuses.
     */
    fun readGatewayList(gateway: ComLink): List<GatewayEntry> {
        var addresses = readDid(gateway, 0x2A2A)
        if (addresses.data == null && addresses.nrc != null) {
            gateway.request(Uds.EXTENDED_SESSION)
            addresses = readDid(gateway, 0x2A2A)
        }
        val list = addresses.data ?: throw VciException("gateway list (22 2A 2A) not readable: ${addresses.text}")
        val installed = readDid(gateway, 0x2A26).data
        val faults = readDid(gateway, 0x2A28).data
        val segments = readDid(gateway, 0x2A29).data
        return list.indices
            .filter { list[it] != 0.toByte() }
            .map { i ->
                GatewayEntry(
                    address = list.u8(i),
                    installed = installed?.let { bit(it, i) } ?: false,
                    hasFault = faults?.let { bit(it, i) } ?: false,
                    segment = segments?.takeIf { i < it.size }?.u8(i),
                )
            }
    }

    /**
     * TP2.0 gateway installation list `22 04 A1` (FINDINGS 17.2): 4-byte entries `address, TP2.0 destination,
     * flags (bit 0 installed, bit 2 has fault), segment`. ODIS runs routine `31 B8` first; not needed (and not
     * allowed for us).
     */
    fun readGatewayListTp20(gateway: ComLink): List<GatewayEntry> {
        val value = readDid(gateway, DID_TP20_GATEWAY_LIST)
        val list = value.data ?: throw VciException("gateway list (22 04 A1) not readable: ${value.text}")
        return parseTp20GatewayList(list)
    }

    internal fun parseTp20GatewayList(list: ByteArray): List<GatewayEntry> =
        (0 until list.size / 4).map { i ->
            val o = i * 4
            val flags = list.u8(o + 2)
            GatewayEntry(
                address = list.u8(o),
                installed = flags and 0x01 != 0,
                hasFault = flags and 0x04 != 0,
                segment = list.u8(o + 3),
                tp20Dest = list.u8(o + 1).takeIf { it != 0 },
            )
        }

    private const val DID_TP20_GATEWAY_LIST = 0x04A1

    /** MSB-first bit [index] of [mask] (FINDINGS 7.5a). */
    private fun bit(
        mask: ByteArray,
        index: Int,
    ) = index / 8 < mask.size && (mask.u8(index / 8) shr (7 - index % 8)) and 1 == 1
}
