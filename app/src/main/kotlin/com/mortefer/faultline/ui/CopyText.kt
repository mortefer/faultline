package com.mortefer.faultline.ui

import com.mortefer.faultline.core.Dtc
import com.mortefer.faultline.data.FaultText
import com.mortefer.faultline.data.IdentItem
import com.mortefer.faultline.data.ModuleSummary

/** Plain-text forms for the clipboard (owner requirement: identification copyable). */
object CopyText {
    fun moduleTitle(m: ModuleSummary) = "${m.address} ${m.name}" + (m.transport?.let { " ($it)" } ?: "")

    fun ident(
        m: ModuleSummary,
        items: List<IdentItem>,
    ): String = (listOf(moduleTitle(m)) + items.map { "${it.label}: ${it.value}" }).joinToString("\n")

    fun allIdent(
        modules: List<ModuleSummary>,
        idents: Map<String, List<IdentItem>>,
    ): String =
        modules.joinToString("\n\n") { m ->
            val items = idents[m.address]
            when {
                !m.reachable -> moduleTitle(m) + "\n(not reachable yet)"
                items == null -> moduleTitle(m) + "\nPart number: ${m.partNumber ?: "?"}\n(identification not read yet)"
                else -> ident(m, items)
            }
        }

    fun dtc(
        d: Dtc,
        address: String?,
        text: FaultText? = null,
    ) = d.toString() +
        (d.saeCodeIn(address)?.takeIf { d.vagNumber != null }?.let { "  $it" } ?: "") +
        (text?.description?.takeIf { it.isNotEmpty() }?.let { "\n  $it" } ?: "")

    fun dtcs(
        m: ModuleSummary,
        list: List<Dtc>,
        describe: (Dtc) -> FaultText? = { null },
    ) = (listOf(moduleTitle(m)) + list.map { dtc(it, m.address, describe(it)) }.ifEmpty { listOf("no stored faults") })
        .joinToString("\n")
}
