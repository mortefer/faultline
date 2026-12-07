package com.mortefer.faultline.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Garage
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.ui.Connection
import com.mortefer.faultline.ui.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(
    state: UiState,
    sourceDescription: String,
    onConnect: () -> Unit,
    onSettings: () -> Unit,
    onGarage: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Faultline") },
                actions = {
                    IconButton(onClick = onGarage) { Icon(Icons.Outlined.Garage, "Garage") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Outlined.Router,
                contentDescription = null,
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))
            Text("VNCI 6154A", style = MaterialTheme.typography.headlineSmall)
            Text(
                when (state.connection) {
                    Connection.DISCONNECTED -> "Not connected"
                    Connection.CONNECTING -> "Connecting…"
                    Connection.CONNECTED -> "Connected"
                    Connection.FAILED -> "Connection failed"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.connection == Connection.CONNECTING && !state.demo) {
                Text(
                    "Android may ask to connect to the VNCI's WiFi: accept it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            state.error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = onConnect,
                enabled = state.connection != Connection.CONNECTING,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                if (state.connection == Connection.CONNECTING) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Text("Connect", style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onGarage, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(Icons.Outlined.Garage, null)
                Spacer(Modifier.width(8.dp))
                Text("Garage: saved scans")
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Ignition on. To clear faults, the engine must be off.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (state.demo) {
                Spacer(Modifier.height(24.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.Info, null)
                        Text("Demo mode", style = MaterialTheme.typography.titleSmall)
                        Text(
                            sourceDescription,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
