package com.mortefer.faultline.data

import com.mortefer.faultline.core.Diagnostics
import com.mortefer.faultline.core.asciiOrNull
import com.mortefer.faultline.core.toHex

/** Display labels and order for identification DIDs. Unknown DIDs are shown as "DID xxxx". */
object IdentLabels {
    private val LABELS =
        linkedMapOf(
            0xF187 to "Part number",
            0xF189 to "Software version",
            0xF191 to "Hardware part number",
            0xF1A3 to "Hardware version",
            0xF197 to "System name",
            0xF1AA to "Component",
            0xF18C to "Serial number",
            0xF17C to "FAZIT ID",
            0x0600 to "Coding",
            0xF19E to "ODX file",
            0xF1A2 to "ODX file version",
            0xF1A0 to "Data set part number",
            0xF1A1 to "Data set version",
        )

    const val PART_NUMBER = 0xF187
    const val SOFTWARE_VERSION = 0xF189
    const val SYSTEM_NAME = 0xF197
    const val COMPONENT = 0xF1AA

    fun label(did: Int) =
        LABELS[did]
            ?: when {
                did == Diagnostics.KWP_9B_OTHER -> {
                    "KWP 1A 9B data"
                }

                did == Diagnostics.KWP_91_OTHER -> {
                    "KWP 1A 91 other"
                }

                did in Diagnostics.KWP_9B_SUBSYSTEM until Diagnostics.KWP_9B_SUBSYSTEM + 0xFF -> {
                    "Subsystem ${did - Diagnostics.KWP_9B_SUBSYSTEM + 1}"
                }

                else -> {
                    "DID %04X".format(did)
                }
            }

    /** Known DIDs first in a fixed order, the rest by number. */
    fun sortKey(did: Int): Int = LABELS.keys.indexOf(did).let { if (it >= 0) it else 1000 + did }

    /** ASCII when printable (trimmed), else hex bytes. */
    fun value(bytes: ByteArray): String = bytes.asciiOrNull()?.trim() ?: bytes.toHex()
}
