package com.mortefer.faultline.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.data.Car
import com.mortefer.faultline.data.ScanRecord
import com.mortefer.faultline.ui.theme.CodeStyle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")

fun formatTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DATE_TIME)

/** The Garage: every car that was scanned, newest scan first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GarageScreen(
    cars: List<Car>,
    onOpenCar: (String) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Garage") },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                    ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (cars.isEmpty()) {
                item {
                    Text(
                        "No cars yet. Every scan is saved here automatically.",
                        modifier = Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(cars, key = { it.key }) { car ->
                val last = car.scans.firstOrNull()
                ListItem(
                    modifier = Modifier.clickable { onOpenCar(car.key) },
                    leadingContent = { Icon(Icons.Outlined.DirectionsCar, null) },
                    headlineContent = { Text(car.name) },
                    overlineContent = car.vin?.let { { Text(it, style = CodeStyle) } },
                    supportingContent = {
                        Text(
                            buildString {
                                append("${car.scans.size} scan(s)")
                                if (last != null) {
                                    append(" · last ${formatTime(last.startedAt)} · ")
                                    append(faultSummary(last))
                                }
                            },
                        )
                    },
                )
                HorizontalDivider()
            }
        }
    }
}

private fun faultSummary(scan: ScanRecord) =
    if (scan.faultModuleCount == 0) "no faults" else "${scan.faultCount} fault(s) in ${scan.faultModuleCount} module(s)"

/** One car: its scans (newest first) with their clears; rename / delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarScreen(
    car: Car?,
    onOpenScan: (ScanRecord) -> Unit,
    onRename: (String) -> Unit,
    onDeleteCar: () -> Unit,
    onDeleteScan: (ScanRecord) -> Unit,
    onBack: () -> Unit,
) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteCar by rememberSaveable { mutableStateOf(false) }
    var deleteScan by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(car?.name ?: "Car", maxLines = 1) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                    ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                actions = {
                    if (car != null) {
                        IconButton(onClick = { renaming = true }) { Icon(Icons.Outlined.Edit, "Rename") }
                        IconButton(onClick = { confirmDeleteCar = true }) { Icon(Icons.Outlined.Delete, "Delete car") }
                    }
                },
            )
        },
    ) { padding ->
        if (car == null) return@Scaffold
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            car.vin?.let { vin ->
                item {
                    SelectionContainer {
                        Text(
                            "VIN $vin",
                            style = CodeStyle,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            items(car.scans, key = { it.id }) { scan ->
                ListItem(
                    modifier = Modifier.clickable { onOpenScan(scan) },
                    headlineContent = { Text(formatTime(scan.startedAt)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${scan.modules.size} modules · ${faultSummary(scan)}")
                            scan.clears.forEach { c ->
                                Text(
                                    "Cleared ${c.address}: ${if (c.accepted) "accepted" else "not accepted"}" +
                                        (c.after?.let { ", ${it.size} came back" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    trailingContent = {
                        IconButton(onClick = { deleteScan = scan.id }) { Icon(Icons.Outlined.Delete, "Delete scan") }
                    },
                )
                HorizontalDivider()
            }
        }
    }
    if (car == null) return
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(car.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename car") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    onRename(name)
                    renaming = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (confirmDeleteCar) {
        AlertDialog(
            onDismissRequest = { confirmDeleteCar = false },
            title = { Text("Delete ${car.name}?") },
            text = { Text("All ${car.scans.size} saved scan(s) of this car are deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteCar = false
                    onDeleteCar()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteCar = false }) { Text("Cancel") } },
        )
    }
    deleteScan?.let { id ->
        val scan = car.scans.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { deleteScan = null },
            title = { Text("Delete scan?") },
            text = { Text(scan?.let { formatTime(it.startedAt) } ?: id) },
            confirmButton = {
                TextButton(onClick = {
                    deleteScan = null
                    scan?.let(onDeleteScan)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteScan = null }) { Text("Cancel") } },
        )
    }
}
