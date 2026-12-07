package com.mortefer.faultline.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.data.AppSettings
import com.mortefer.faultline.data.Settings

/** VNCI WiFi settings and demo mode. Saved when leaving the screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: Settings,
    connected: Boolean,
    onSave: (Settings) -> Unit,
    onBack: () -> Unit,
) {
    var ssid by rememberSaveable { mutableStateOf(settings.ssid) }
    var password by rememberSaveable { mutableStateOf(settings.password) }
    var demo by rememberSaveable { mutableStateOf(settings.demo) }
    var identDuringScan by rememberSaveable { mutableStateOf(settings.identDuringScan) }
    var show by rememberSaveable { mutableStateOf(false) }
    val saveAndBack = {
        onSave(Settings(ssid = ssid, password = password, demo = demo, identDuringScan = identDuringScan))
        onBack()
    }
    BackHandler(onBack = saveAndBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(
                        onClick = saveAndBack,
                    ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Save and go back") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("VNCI WiFi", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it },
                label = { Text("Network name (SSID)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { show = !show }) {
                        Icon(
                            if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            if (show) "Hide" else "Show",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Leave the name as \"${AppSettings.SSID_PREFIX}\" to accept any VNCI hotspot, or enter the full " +
                    "name (VAS6154-<serial>). Factory password: ${AppSettings.FACTORY_PASSWORD}. " +
                    "If the phone is already on the VNCI WiFi, that connection is used.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ListItem(
                headlineContent = { Text("Read identification during scan") },
                supportingContent = {
                    Text(
                        "Part numbers etc. of every module while scanning (slower). Off: use \"Read identification\" on the module list.",
                    )
                },
                trailingContent = { Switch(checked = identDuringScan, onCheckedChange = { identDuringScan = it }) },
            )
            ListItem(
                headlineContent = { Text("Demo mode") },
                supportingContent = {
                    Text(
                        if (connected) {
                            "Disconnect first to switch"
                        } else {
                            "Recorded data from the test car; no VNCI needed"
                        },
                    )
                },
                trailingContent = { Switch(checked = demo, onCheckedChange = { demo = it }, enabled = !connected) },
            )
        }
    }
}
