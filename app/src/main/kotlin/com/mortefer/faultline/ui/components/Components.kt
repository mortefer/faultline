package com.mortefer.faultline.ui.components

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.data.VciStatus
import com.mortefer.faultline.data.formatVolts
import com.mortefer.faultline.ui.theme.CodeStyle
import com.mortefer.faultline.ui.theme.okColors
import kotlinx.coroutines.launch

/** Returns a function that puts text on the clipboard (Android 13+ shows its own confirmation). */
@Composable
fun rememberCopy(): (label: String, text: String) -> Unit {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return { label, text ->
        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text))) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, "Copied $label", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun CopyButton(
    label: String,
    text: String,
    modifier: Modifier = Modifier,
) {
    val copy = rememberCopy()
    IconButton(onClick = { copy(label, text) }, modifier = modifier) {
        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy $label", modifier = Modifier.size(20.dp))
    }
}

/** Badge colour of a module: red with faults, green when read and clean, neutral when not known yet. */
enum class ModuleHealth { FAULT, OK, UNKNOWN }

/** The module address in a small rounded box, e.g. "5F". */
@Composable
fun AddressBadge(
    address: String,
    health: ModuleHealth,
) {
    val colors = MaterialTheme.colorScheme
    val ok = okColors
    val (container, content) =
        when (health) {
            ModuleHealth.FAULT -> colors.errorContainer to colors.onErrorContainer
            ModuleHealth.OK -> ok.container to ok.content
            ModuleHealth.UNKNOWN -> colors.secondaryContainer to colors.onSecondaryContainer
        }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = container,
        contentColor = content,
    ) {
        Box(
            Modifier.widthIn(min = 40.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(address, style = CodeStyle.merge(MaterialTheme.typography.titleSmall), fontWeight = FontWeight.Bold)
        }
    }
}

/** Battery, ignition and WiFi signal as chips. */
@Composable
fun StatusStrip(
    vci: VciStatus,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(
            onClick = {},
            label = { Text(formatVolts(vci.batteryMillivolts)) },
            leadingIcon = { Icon(Icons.Outlined.BatteryStd, null, Modifier.size(18.dp)) },
        )
        AssistChip(
            onClick = {},
            label = { Text(if (vci.ignitionOn) "Ignition on" else "Ignition off") },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Key,
                    null,
                    Modifier.size(18.dp),
                    tint = if (vci.ignitionOn) MaterialTheme.colorScheme.primary else Color.Gray,
                )
            },
        )
        vci.rssi?.let {
            AssistChip(
                onClick = {},
                label = { Text("$it dBm") },
                leadingIcon = { Icon(Icons.Outlined.Wifi, null, Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}
