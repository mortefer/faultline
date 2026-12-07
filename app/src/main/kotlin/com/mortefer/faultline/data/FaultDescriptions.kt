package com.mortefer.faultline.data

import android.content.Context
import com.mortefer.faultline.core.Dtc
import java.io.Reader

/** What the fault table says about one code. Lists are already split into items. */
data class FaultText(
    val title: String,
    val description: String,
    val symptoms: List<String>,
    val causes: List<String>,
    val solutions: List<String>,
    val notes: String?,
)

/**
 * Fault descriptions from the owner's local table `assets/faults/fault_codes_db.csv` (copied from
 * `errors/` at build time, git-ignored, see app/build.gradle.kts). Columns used: `all_codes`,
 * `vag_code`, `p_code`, `decimal_code`, `title`, `description`, `symptoms`, `causes`, `solutions`,
 * `special_notes`; list cells separate items with " | ". Small enough to keep in memory.
 */
class FaultDescriptions private constructor(
    private val byKey: Map<String, FaultText>,
) {
    val size: Int get() = byKey.values.toSet().size
    val isEmpty: Boolean get() = byKey.isEmpty()

    /** Text for [dtc] read from the module at [address] (the address decides whether its SAE form applies). */
    fun find(
        dtc: Dtc,
        address: String?,
    ): FaultText? = dtc.lookupKeys(address).firstNotNullOfOrNull { byKey[it.uppercase()] }

    companion object {
        const val ASSET = "faults/fault_codes_db.csv"
        val EMPTY = FaultDescriptions(emptyMap())

        /** Loads the bundled table; [EMPTY] if this build has none. */
        fun load(context: Context): FaultDescriptions =
            try {
                context.assets
                    .open(ASSET)
                    .bufferedReader(Charsets.UTF_8)
                    .use(::parse)
            } catch (_: java.io.FileNotFoundException) {
                EMPTY
            }

        fun parse(reader: Reader): FaultDescriptions {
            val rows = Csv.read(reader).iterator()
            if (!rows.hasNext()) return EMPTY
            val header = rows.next().map { it.trim().removePrefix("") }
            val col = header.withIndex().associate { (i, name) -> name to i }

            fun List<String>.cell(name: String) = col[name]?.let { getOrNull(it) }?.trim().orEmpty()

            fun List<String>.items(name: String) = cell(name).split(" | ").map { it.trim() }.filter { it.isNotEmpty() }

            val map = HashMap<String, FaultText>()
            for (row in rows) {
                val text =
                    FaultText(
                        title = row.cell("title"),
                        description = row.cell("description"),
                        symptoms = row.items("symptoms"),
                        causes = row.items("causes"),
                        solutions = row.items("solutions"),
                        notes = row.cell("special_notes").ifEmpty { null },
                    )
                if (text.description.isEmpty() && text.causes.isEmpty() && text.solutions.isEmpty()) continue
                val keys =
                    listOf("all_codes", "vag_code", "p_code", "decimal_code", "title")
                        .flatMap { row.cell(it).split('|', '/') }
                        .map { it.trim().uppercase() }
                        .filter { it.isNotEmpty() }
                for (key in keys) map.putIfAbsent(key, text)
            }
            return FaultDescriptions(map)
        }
    }
}

/** Minimal RFC 4180 reader: quoted fields, doubled quotes, line breaks inside quotes. */
private object Csv {
    fun read(reader: Reader): Sequence<List<String>> =
        sequence {
            val row = mutableListOf<String>()
            val field = StringBuilder()
            var quoted = false
            var c = reader.read()
            while (c != -1) {
                val ch = c.toChar()
                if (quoted) {
                    if (ch == '"') {
                        val next = reader.read()
                        if (next == '"'.code) {
                            field.append('"')
                        } else {
                            quoted = false
                            c = next
                            continue
                        }
                    } else {
                        field.append(ch)
                    }
                } else {
                    when (ch) {
                        '"' -> {
                            quoted = true
                        }

                        ',' -> {
                            row += field.toString()
                            field.clear()
                        }

                        '\n' -> {
                            row += field.toString()
                            field.clear()
                            yield(row.toList())
                            row.clear()
                        }

                        '\r' -> {}

                        else -> {
                            field.append(ch)
                        }
                    }
                }
                c = reader.read()
            }
            if (field.isNotEmpty() || row.isNotEmpty()) {
                row += field.toString()
                yield(row.toList())
            }
        }
}
