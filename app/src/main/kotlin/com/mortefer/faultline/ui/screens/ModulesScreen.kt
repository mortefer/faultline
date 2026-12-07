package com.mortefer.faultline.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.core.DtcState
import com.mortefer.faultline.data.ModuleSummary
import com.mortefer.faultline.ui.CopyText
import com.mortefer.faultline.ui.Review
import com.mortefer.faultline.ui.UiState
import com.mortefer.faultline.ui.components.AddressBadge
import com.mortefer.faultline.ui.components.ModuleHealth
import com.mortefer.faultline.ui.components.SectionHeader
import com.mortefer.faultline.ui.components.StatusStrip
import com.mortefer.faultline.ui.components.rememberCopy
import com.mortefer.faultline.ui.theme.CodeStyle
import com.mortefer.faultline.ui.theme.okColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesScreen(
    state: UiState,
    onOpen: (String) -> Unit,
    onRefresh: () -> Unit,
    onReadIdent: () -> Unit,
    onSettings: () -> Unit,
    onLog: () -> Unit,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit = {},
) {
    val copy = rememberCopy()
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        state.review?.carName
                            ?: if (state.modules.isEmpty()) "Modules" else "${state.modules.size} modules",
                        maxLines = 1,
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            copy(
                                "identification of all modules",
                                CopyText.allIdent(state.modules, state.idents),
                            )
                        },
                        enabled = state.modules.isNotEmpty(),
                    ) { Icon(Icons.Outlined.ContentCopy, "Copy identification of all modules") }
                    if (state.review == null) {
                        IconButton(
                            onClick = onRefresh,
                            enabled = !state.modulesLoading,
                        ) { Icon(Icons.Outlined.Refresh, "Rescan") }
                    }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Log") }, onClick = {
                            menu = false
                            onLog()
                        })
                        DropdownMenuItem(text = { Text("Settings") }, onClick = {
                            menu = false
                            onSettings()
                        })
                        DropdownMenuItem(text = {
                            Text(
                                if (state.review !=
                                    null
                                ) {
                                    "Close saved scan"
                                } else {
                                    "Disconnect"
                                },
                            )
                        }, onClick = {
                            menu = false
                            onDisconnect()
                        })
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                state.review?.let { ReviewBanner(it) }
                state.vci?.let { StatusStrip(it, Modifier.padding(horizontal = 16.dp)) }
                state.error?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                if (state.connectionLost && state.review == null) {
                    OutlinedButton(
                        onClick = onReconnect,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) { Text("Reconnect") }
                }
                val missingIdent = state.modules.count { it.reachable && it.address !in state.idents }
                if (state.review == null && (missingIdent > 0 || state.identLoading)) {
                    OutlinedButton(
                        onClick = onReadIdent,
                        enabled = !state.identLoading && !state.modulesLoading,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Outlined.Badge, null, Modifier.size(18.dp))
                        val label =
                            if (state.identLoading) {
                                "Reading identification…"
                            } else {
                                "Read identification ($missingIdent modules)"
                            }
                        Text("  $label")
                    }
                }
                if (state.modulesLoading || state.loading.isNotEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            }
            val faults = state.faultModules
            if (faults.isNotEmpty()) {
                item { SectionHeader("With faults (${faults.size})") }
                items(faults, key = { "f" + it.address }) { ModuleRow(it, state, onOpen) }
                item { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            }
            if (state.modules.isNotEmpty()) {
                item { SectionHeader("All modules") }
                items(state.modules, key = { it.address }) { ModuleRow(it, state, onOpen) }
            }
        }
    }
}

/** Shown while a saved scan is reviewed: when it was taken and the clears done in it. */
@Composable
private fun ReviewBanner(review: Review) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("Saved scan · ${formatTime(review.startedAt)}", style = MaterialTheme.typography.titleSmall)
            Text("Read-only. Values as they were at that time.", style = MaterialTheme.typography.bodySmall)
            review.clears.forEach { c ->
                Text(
                    "Cleared ${c.address} at ${formatTime(c.at)}: ${c.detail}" +
                        (
                            c.after?.let { list ->
                                "; came back: " +
                                    list.joinToString { it.displayCode }.ifEmpty { "none" }
                            }
                                ?: ""
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ModuleRow(
    m: ModuleSummary,
    state: UiState,
    onOpen: (String) -> Unit,
) {
    val dtcs = state.dtcs[m.address]
    val hasFault = dtcs?.isNotEmpty() ?: m.gatewayFault
    ListItem(
        modifier = Modifier.clickable(enabled = m.reachable) { onOpen(m.address) },
        leadingContent = {
            val health =
                when {
                    hasFault -> ModuleHealth.FAULT
                    dtcs != null -> ModuleHealth.OK
                    else -> ModuleHealth.UNKNOWN
                }
            AddressBadge(m.address, health)
        },
        overlineContent = { Text(m.transport ?: "not reachable yet") },
        headlineContent = { Text(m.name) },
        supportingContent = {
            dtcs?.takeIf { it.isNotEmpty() }?.let { list ->
                val active = list.count { it.state == DtcState.ACTIVE }
                Text(
                    "${list.size} fault(s)" + if (active > 0) ", $active active" else ", stored only",
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (active >
                            0
                        ) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }
            val part = listOfNotNull(m.partNumber, m.softwareVersion?.let { "SW $it" }, m.component).joinToString(" · ")
            if (part.isNotEmpty()) Text(part, style = CodeStyle.merge(MaterialTheme.typography.bodySmall))
            state.moduleErrors[m.address]?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                )
            }
        },
        trailingContent = {
            when {
                !m.reachable -> {
                    Icon(Icons.Outlined.LinkOff, "Not reachable", tint = MaterialTheme.colorScheme.outline)
                }

                m.address in state.loading && dtcs == null -> {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }

                dtcs == null && m.address in state.moduleErrors -> {
                    Icon(Icons.Outlined.ErrorOutline, "Read failed", tint = MaterialTheme.colorScheme.error)
                }

                dtcs == null && m.gatewayFault -> {
                    Icon(Icons.Outlined.WarningAmber, "Gateway reports a fault", tint = MaterialTheme.colorScheme.error)
                }

                dtcs == null -> {}

                dtcs.isEmpty() -> {
                    Icon(Icons.Outlined.CheckCircle, "No faults", tint = okColors.icon)
                }

                else -> {
                    // Red when at least one fault is active now; neutral when all are only stored.
                    val active = dtcs.count { it.state == DtcState.ACTIVE }
                    val colors = MaterialTheme.colorScheme
                    Badge(
                        containerColor = if (active > 0) colors.error else colors.surfaceVariant,
                        contentColor = if (active > 0) colors.onError else colors.onSurfaceVariant,
                    ) {
                        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(14.dp))
                        Text(" ${dtcs.size}")
                    }
                }
            }
        },
    )
}
