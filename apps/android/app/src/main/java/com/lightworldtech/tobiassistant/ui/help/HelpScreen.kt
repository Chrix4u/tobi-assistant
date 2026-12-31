package com.lightworldtech.tobiassistant.ui.help

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication

/**
 * In-app Help and Quick Start (TA-001A P1-14). Everything a first-time
 * user needs, readable with TalkBack without any outside documentation:
 * headings are marked as semantic headings and the whole screen is one
 * linear reading order.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(app: TobiApplication, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.help_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HelpSection(stringResource(R.string.help_section_quickstart)) {
                HelpBody(stringResource(R.string.help_quickstart_body))
            }
            HelpSection(stringResource(R.string.help_section_scan)) {
                HelpBody(stringResource(R.string.help_scan_body))
            }
            HelpSection(stringResource(R.string.help_section_read)) {
                HelpBody(stringResource(R.string.help_read_body))
            }
            HelpSection(stringResource(R.string.help_section_navigate)) {
                HelpBody(stringResource(R.string.help_navigate_body))
            }
            HelpSection(stringResource(R.string.help_section_search)) {
                HelpBody(stringResource(R.string.help_search_body))
            }
            HelpSection(stringResource(R.string.help_section_export)) {
                HelpBody(stringResource(R.string.help_export_body))
            }
            HelpSection(stringResource(R.string.help_section_share)) {
                HelpBody(stringResource(R.string.help_share_body))
            }
            HelpSection(stringResource(R.string.help_section_privacy)) {
                HelpBody(stringResource(R.string.help_privacy_body))
            }
            HelpSection(stringResource(R.string.help_section_troubleshooting)) {
                HelpBody(stringResource(R.string.help_troubleshooting_body))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HelpSection(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() }
        )
        Spacer(Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun HelpBody(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}
