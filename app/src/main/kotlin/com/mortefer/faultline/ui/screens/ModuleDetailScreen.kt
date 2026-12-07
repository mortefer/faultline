package com.mortefer.faultline.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.core.Dtc
import com.mortefer.faultline.core.DtcState
import com.mortefer.faultline.core.LinkProtocol
import com.mortefer.faultline.data.ComponentIds
import com.mortefer.faultline.data.FaultDescriptions
import com.mortefer.faultline.data.FaultText
import com.mortefer.faultline.data.IdentItem
import com.mortefer.faultline.data.ModuleSummary
import com.mortefer.faultline.ui.ClearFlow
import com.mortefer.faultline.ui.CopyText
import com.mortefer.faultline.ui.UiState
import com.mortefer.faultline.ui.components.CopyButton
import com.mortefer.faultline.ui.components.rememberCopy
import com.mortefer.faultline.ui.theme.CodeStyle
import com.mortefer.faultline.ui.theme.okColors
import java.net.URLEncoder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleDetailScreen(
    state: UiState,
    address: String,
    clearBlocker: String?,
    faultTexts: FaultDescriptions,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onStartClear: () -> Unit,
    onConfirmClear: () -> Unit,
    onDismissClear: () -> Unit,
) {
    val module = state.module(address) ?: return
    val dtcs = state.dtcs[address]
    val ident = state.idents[address]
    val loading = address in state.loading
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${module.address} ${module.name}", maxLines = 1) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                    ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !loading,
                    ) { Icon(Icons.Outlined.Refresh, "Read again") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Header(module)
            state.moduleErrors[address]?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                )
            }
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Faults" + (dtcs?.let { " (${it.size})" } ?: "")) })
                Tab(tab == 1, onClick = { tab = 1 }, text = { Text("Identification") })
            }
            when (tab) {
                0 -> FaultsTab(module, dtcs, loading, clearBlocker, faultTexts, state.carName, onStartClear)
                else -> IdentTab(module, ident, loading)
            }
        }
    }
    state.clear?.takeIf { it.address == address }?.let { flow ->
        ClearDialog(module, flow, clearBlocker, onConfirmClear, onDismissClear)
    }
}

/** Part number, software version, hardware and component: always visible, selectable, copyable. */
@Composable
private fun Header(m: ModuleSummary) {
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(
            Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionContainer(Modifier.weight(1f)) {
                Column {
                    Text(
                        m.partNumber ?: "Part number unknown",
                        style = CodeStyle.merge(MaterialTheme.typography.titleLarge),
                    )
                    Text(
                        listOfNotNull(
                            m.softwareVersion?.let { "SW $it" },
                            m.component,
                            m.systemName,
                        ).joinToString(" · "),
                        style = CodeStyle.merge(MaterialTheme.typography.bodyMedium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    m.transport?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
            m.partNumber?.let { CopyButton("part number", it) }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FaultsTab(
    m: ModuleSummary,
    dtcs: List<Dtc>?,
    loading: Boolean,
    clearBlocker: String?,
    faultTexts: FaultDescriptions,
    carName: String?,
    onStartClear: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Spacer(Modifier.height(8.dp)) }
            when {
                dtcs == null -> {
                    item { Loading(loading) }
                }

                dtcs.isEmpty() -> {
                    item {
                        Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = okColors.icon)
                            Spacer(Modifier.width(8.dp))
                            Text("No stored faults")
                        }
                    }
                }

                else -> {
                    item {
                        val copy = rememberCopy()
                        TextButton(
                            onClick = { copy("faults", CopyText.dtcs(m, dtcs) { faultTexts.find(it, m.address) }) },
                        ) {
                            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy all faults")
                        }
                    }
                    items(dtcs, key = { it.code }) {
                        FaultCard(it, m.address, faultTexts.find(it, m.address), !faultTexts.isEmpty, carName)
                    }
                }
            }
        }
        if (!dtcs.isNullOrEmpty()) {
            Column(Modifier.padding(16.dp)) {
                clearBlocker?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                }
                FilledTonalButton(
                    onClick = onStartClear,
                    enabled = clearBlocker == null && !loading,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                ) {
                    Icon(Icons.Outlined.DeleteSweep, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Clear faults")
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FaultCard(
    d: Dtc,
    address: String,
    text: FaultText?,
    haveTable: Boolean,
    carName: String?,
) {
    var expanded by rememberSaveable(d.code) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    val active = d.state == DtcState.ACTIVE
    Card {
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SelectionContainer {
                    Column {
                        Text(
                            d.displayCode,
                            style = CodeStyle.merge(MaterialTheme.typography.titleMedium),
                            color = if (active) colors.error else colors.onSurface,
                        )
                        Text(
                            detailLine(d, address),
                            style = CodeStyle.merge(MaterialTheme.typography.bodySmall),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        d.kwpFaultTypeText?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        when {
                            text != null && text.description.isNotEmpty() -> {
                                Text(text.description, style = MaterialTheme.typography.bodyLarge)
                                ComponentIds.explain(text.description)?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }

                            haveTable -> {
                                Text(
                                    "No description in the fault table",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StateChip(d.state)
                    if (d.warningLamp) SuggestionChip(onClick = {}, label = { Text("Warning lamp") })
                }
                if (text != null &&
                    (text.causes.isNotEmpty() || text.solutions.isNotEmpty() || text.symptoms.isNotEmpty())
                ) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Hide causes and solutions" else "Causes and solutions")
                    }
                    if (expanded) FaultDetails(text)
                }
            }
            Column {
                CopyButton("fault code", CopyText.dtc(d, address, text))
                IconButton(onClick = { uriHandler.openUri(googleSearchUrl(carName, d, address, text)) }) {
                    Icon(Icons.Outlined.Search, "Search on Google")
                }
            }
        }
    }
}

/**
 * Small grey line under the code: raw bytes, SAE code (UDS engine/gearbox only, see [Dtc.saeCode]), raw status
 * and KWP fault type.
 */
private fun detailLine(
    d: Dtc,
    address: String,
) = listOfNotNull(
    d.codeHex,
    d.saeCodeIn(address)?.takeIf { d.vagNumber != null },
    "status %02X".format(d.status),
    d.kwpFaultType?.let { "type %02d".format(it) },
).joinToString(" · ")

/**
 * Google search for "<car> DTC <code> <description> <fault type text>" (owner's format). A VAG number goes in
 * without leading zeros, as VCDS prints it ("1555"), plus its SAE code where valid.
 */
private fun googleSearchUrl(
    carName: String?,
    d: Dtc,
    address: String,
    text: FaultText?,
): String {
    val code = d.vagNumber?.trimStart('0')?.ifEmpty { "0" } ?: d.displayCode
    val sae = d.saeCodeIn(address)?.takeIf { d.vagNumber != null }
    val query =
        listOfNotNull(carName, "DTC", code, sae, text?.description?.ifEmpty { null }, d.kwpFaultTypeText)
            .joinToString(" ")
    return "https://www.google.com/search?q=" + URLEncoder.encode(query, "UTF-8") // the Charset overload needs API 33
}

/** Active (red, filled) / intermittent / pending (tinted) / stored (plain). */
@Composable
private fun StateChip(state: DtcState) {
    val colors = MaterialTheme.colorScheme
    val (container, content) =
        when (state) {
            DtcState.ACTIVE -> colors.error to colors.onError
            DtcState.INTERMITTENT, DtcState.PENDING -> colors.tertiaryContainer to colors.onTertiaryContainer
            DtcState.STORED -> colors.surfaceVariant to colors.onSurfaceVariant
        }
    SuggestionChip(
        onClick = {},
        label = { Text(state.label) },
        colors = SuggestionChipDefaults.suggestionChipColors(containerColor = container, labelColor = content),
        border = null,
    )
}

/** Symptoms, causes, solutions and notes from the fault table, selectable. */
@Composable
private fun FaultDetails(text: FaultText) {
    SelectionContainer {
        Column(Modifier.padding(end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "Symptoms" to text.symptoms,
                "Possible causes" to text.causes,
                "Possible solutions" to text.solutions,
            ).filter { it.second.isNotEmpty() }
                .forEach { (heading, items) ->
                    Column {
                        Text(
                            heading,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            text.notes?.let {
                Column {
                    Text(
                        "Notes",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun IdentTab(
    m: ModuleSummary,
    items: List<IdentItem>?,
    loading: Boolean,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (items == null) {
            item { Loading(loading) }
            return@LazyColumn
        }
        item {
            val copy = rememberCopy()
            OutlinedButton(
                onClick = { copy("identification", CopyText.ident(m, items)) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Copy all identification")
            }
        }
        items(items, key = { it.did }) { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SelectionContainer {
                        Text(item.value, style = CodeStyle.merge(MaterialTheme.typography.bodyLarge))
                    }
                }
                CopyButton(item.label, item.value)
            }
        }
    }
}

@Composable
private fun Loading(loading: Boolean) {
    Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(if (loading) "Reading…" else "Not read yet")
    }
}

/** Confirm → running → result with the faults that came back. */
@Composable
private fun ClearDialog(
    m: ModuleSummary,
    flow: ClearFlow,
    clearBlocker: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val done = flow.result != null
    AlertDialog(
        onDismissRequest = { if (!flow.running) onDismiss() },
        icon = { Icon(Icons.Outlined.DeleteSweep, null) },
        title = {
            Text(
                when {
                    !done -> "Clear ${flow.before.size} fault(s)?"
                    flow.result?.accepted == true -> "Fault memory cleared"
                    else -> "Not cleared"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${m.address} ${m.name}", style = MaterialTheme.typography.titleSmall)
                when {
                    flow.running -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Clearing, then reading the faults again…")
                        }
                    }

                    done -> {
                        Text("Result: ${flow.result?.detail}")
                        val after = flow.after
                        if (after == null) {
                            Text("Could not read the faults again. Use \"Read again\" to see what is stored now.")
                        } else if (after.isEmpty()) {
                            Text("No faults came back.")
                        } else {
                            Text("${after.size} came back, so their cause is still present:")
                            after.forEach { Text(it.displayCode, style = CodeStyle) }
                        }
                    }

                    else -> {
                        flow.before.forEach { Text(it.displayCode, style = CodeStyle) }
                        Text("Engine off, ignition on. Faults whose cause is still present will come back.")
                        clearBlocker?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = {
            if (done) {
                TextButton(onClick = onDismiss) { Text("Done") }
            } else {
                TextButton(onClick = onConfirm, enabled = !flow.running && clearBlocker == null) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            if (!done) TextButton(onClick = onDismiss, enabled = !flow.running) { Text("Cancel") }
        },
    )
}
