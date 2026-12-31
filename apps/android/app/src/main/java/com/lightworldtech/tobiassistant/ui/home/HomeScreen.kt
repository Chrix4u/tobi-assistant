package com.lightworldtech.tobiassistant.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.ui.components.BigButton
import com.lightworldtech.tobiassistant.ui.components.StatusAnnouncer

/**
 * Accessible home screen: four large labelled actions and a status region
 * that is both displayed and spoken. The whole reading workflow is reachable
 * from here without sighted assistance.
 */
@Composable
fun HomeScreen(
    app: TobiApplication,
    onOpenDocument: (Long) -> Unit,
    onScanAndRead: () -> Unit,
    onMyDocuments: () -> Unit,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    shareIntakeState: com.lightworldtech.tobiassistant.ShareIntake.State =
        com.lightworldtech.tobiassistant.ShareIntake.State.Idle,
    onShareIntakeConsumed: () -> Unit = {}
) {
    val vm: HomeViewModel = viewModel(factory = TobiVmFactory(app))
    val importState by vm.importState.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()

    val pickFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) vm.importUris(uris)
    }

    // React to finished imports by opening the reader; the per-page issue
    // summary (unreadable/empty/low-confidence pages) is announced there.
    LaunchedEffect(importState) {
        val state = importState
        if (state is ImportState.Done) {
            app.pendingImportNote = state.summaryNote.ifEmpty { null }
            vm.consumeResult()
            onOpenDocument(state.documentId)
        }
    }

    // Incoming share / Open-With imports (TA-001A P1-8): same flow, fed by
    // WhatsApp, Gmail, file managers and ACTION_VIEW.
    LaunchedEffect(shareIntakeState) {
        val state = shareIntakeState
        if (state is com.lightworldtech.tobiassistant.ShareIntake.State.Done) {
            onShareIntakeConsumed()
            onOpenDocument(state.documentId)
        }
    }

    val localStatus = when (val state = importState) {
        is ImportState.Idle -> ""
        is ImportState.Working -> state.status
        is ImportState.Done -> ""
        is ImportState.Failed -> (app as android.content.Context)
            .getString(R.string.import_failed, state.reason)
    }
    val shareStatus = when (val state = shareIntakeState) {
        is com.lightworldtech.tobiassistant.ShareIntake.State.Idle -> ""
        is com.lightworldtech.tobiassistant.ShareIntake.State.Working -> state.status
        is com.lightworldtech.tobiassistant.ShareIntake.State.Done -> ""
        is com.lightworldtech.tobiassistant.ShareIntake.State.Failed ->
            (app as android.content.Context).getString(R.string.import_failed, state.reason)
    }
    val statusText = if (localStatus.isNotEmpty()) localStatus else shareStatus

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Wordmark: a yellow speech dot above the brand name.
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primary)
            ) {
                Box(
                    Modifier
                        .padding(14.dp)
                        .size(16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.tertiary)
                )
            }
            Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(R.string.home_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(10.dp))

            BigButton(
                text = stringResource(R.string.home_scan_and_read),
                description = stringResource(R.string.home_scan_hint),
                onClick = onScanAndRead
            )
            BigButton(
                text = stringResource(R.string.home_open_document),
                description = stringResource(R.string.home_open_hint),
                onClick = { pickFiles.launch(arrayOf("image/*", "application/pdf")) }
            )
            BigButton(
                text = stringResource(R.string.home_my_documents),
                description = stringResource(R.string.home_my_documents_hint),
                onClick = onMyDocuments
            )
            BigButton(
                text = stringResource(R.string.home_settings),
                description = stringResource(R.string.home_settings_hint),
                onClick = onSettings
            )
            BigButton(
                text = stringResource(R.string.home_help),
                description = stringResource(R.string.home_help_hint),
                onClick = onHelp
            )

            if (statusText.isNotEmpty()) {
                StatusAnnouncer(message = statusText, settings = settings, speaker = app.speaker)
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.settings_about_text, com.lightworldtech.tobiassistant.BuildConfig.VERSION_NAME ?: "0.1.0"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Minimal factory so Compose can build the HomeViewModel with the app container. */
@Suppress("UNCHECKED_CAST")
class TobiVmFactory(private val app: TobiApplication) : androidx.lifecycle.ViewModelProvider.Factory {
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        return HomeViewModel(app) as T
    }
}
