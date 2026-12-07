package com.mortefer.faultline.core

/**
 * SetComParams blocks (docs/PROTOCOL.md 5.6).
 *
 * ODIS's blocks are byte-identical apart from the link handle and the CAN ID table, so we reuse
 * the 303-byte ISO-TP header ODIS sent (01_phase1_all frame 2894) and append 22-byte ID entries.
 */
object ComParams {
    /** CreateLink type byte: UDS on CAN (ISO-TP). */
    const val LINK_ISOTP = 0x02

    /** CreateLink type byte: VW TP2.0. */
    const val LINK_TP20 = 0x64

    private const val ENTRY_COUNT_OFFSET = 19
    private const val ADDRESSING_OFFSET = 186 // 01 physical, 02 functional (verify meaning)
    private const val ENTRY_LEN = 22

    /** Entry ID type `0005`: 11-bit CAN ID, normal addressing. */
    const val ID_11BIT = 0x0005

    /** Entry ID type `0007`: 29-bit CAN ID. */
    const val ID_29BIT = 0x0007

    private val isoTpHeader: ByteArray by lazy { resource("isotp_header.hex") }

    /** One CAN ID table entry: request/response ID with their ID types (`0005`, `0007`, or `<ext>0D`). */
    data class IdEntry(
        val requestType: Int,
        val requestId: Long,
        val responseType: Int,
        val responseId: Long,
    ) {
        override fun toString() =
            if (requestType == ID_11BIT && responseType == ID_11BIT) {
                "%03X/%03X".format(requestId, responseId)
            } else {
                "%X(%04x)/%X(%04x)".format(requestId, requestType, responseId, responseType)
            }

        companion object {
            fun can11(
                requestId: Int,
                responseId: Int,
            ) = IdEntry(ID_11BIT, requestId.toLong(), ID_11BIT, responseId.toLong())
        }
    }

    /** ODIS's 64-entry functional table for the A6 (MLB) from 01_phase1_all frame 1370. */
    val functionalMlbA6: List<IdEntry> by lazy { parseEntries(resource("functional_entries_mlb_a6.hex")) }

    /**
     * Functional table accepting every 11-bit diagnostic response ID (0x76A–0x7DF, OBD 0x7E8–0x7EF), so a
     * scan needs no per-car table (FINDINGS 17.3). The request is still one frame to 0x700 (FINDINGS 10.1);
     * the A6 accepted a 141-entry table.
     */
    val functionalAll11Bit: List<IdEntry> by lazy {
        ((0x76A..0x7DF) + (0x7E8..0x7EF)).map { IdEntry.can11(Uds.requestIdFor(it), it) }
    }

    private val tp20Template: ByteArray by lazy { resource("tp20_block.hex") }

    /** TP2.0 destination byte positions in the 286-byte block (identical value in both). */
    private val TP20_DEST_OFFSETS = intArrayOf(128, 285)

    /**
     * Block for a VW TP2.0 link to the module with TP2.0 destination [dest] (e.g. 0x26 = driver seat on
     * the A6). All 38 TP2.0 blocks ODIS sent differ only in handle and this byte (FINDINGS 9).
     */
    fun tp20(dest: Int): ByteArray {
        require(dest in 0..0xFF)
        return tp20Template.copyOf().also { block -> TP20_DEST_OFFSETS.forEach { block[it] = dest.toByte() } }
    }

    /** Block for a physical ISO-TP link to one module. */
    fun isoTpPhysical(
        requestId: Int,
        responseId: Int,
    ): ByteArray = isoTp(listOf(IdEntry.can11(requestId, responseId)), functional = false)

    /** Block for a functional ISO-TP link that accepts responses from all [entries]. */
    fun isoTpFunctional(entries: List<IdEntry>): ByteArray = isoTp(entries, functional = true)

    private fun isoTp(
        entries: List<IdEntry>,
        functional: Boolean,
    ): ByteArray {
        require(entries.isNotEmpty())
        val block = isoTpHeader.copyOf(isoTpHeader.size + ENTRY_LEN * entries.size)
        block.putU32(ENTRY_COUNT_OFFSET, entries.size.toLong())
        block[ADDRESSING_OFFSET] = if (functional) 2 else 1
        entries.forEachIndexed { i, e ->
            val off = isoTpHeader.size + i * ENTRY_LEN
            block.putU32(off, i.toLong())
            block.putU16(off + 4, e.requestType)
            block.putU32(off + 6, e.requestId)
            block.putU16(off + 10, e.responseType)
            block.putU32(off + 12, e.responseId)
            // off + 16: 00 00, then FF FF FF FF
            block.putU32(off + 18, 0xFFFFFFFFL)
        }
        return block
    }

    private fun parseEntries(bytes: ByteArray): List<IdEntry> {
        require(bytes.size % ENTRY_LEN == 0)
        return (0 until bytes.size / ENTRY_LEN).map { i ->
            val off = i * ENTRY_LEN
            IdEntry(bytes.u16(off + 4), bytes.u32(off + 6), bytes.u16(off + 10), bytes.u32(off + 12))
        }
    }

    private fun resource(name: String): ByteArray {
        val stream =
            ComParams::class.java.getResourceAsStream("comparams/$name")
                ?: error("missing resource comparams/$name")
        return stream.use { String(it.readBytes(), Charsets.US_ASCII) }.hexToBytes()
    }
}
