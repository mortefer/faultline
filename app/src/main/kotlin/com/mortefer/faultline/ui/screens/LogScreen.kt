package com.mortefer.faultline.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mortefer.faultline.ui.theme.CodeStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(
    lines: List<String>,
    onBack: () -> Unit,
    onShare: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Log (${lines.size})") },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                    ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(
                        onClick = onShare,
                        enabled = lines.isNotEmpty(),
                    ) { Icon(Icons.Outlined.Share, "Share") }
                },
            )
        },
    ) { padding ->
        SelectionContainer(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                items(lines) { Text(it, style = CodeStyle.merge(MaterialTheme.typography.bodySmall), softWrap = false) }
            }
        }
    }
}
