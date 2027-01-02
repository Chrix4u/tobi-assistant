package com.lightworldtech.tobiassistant.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.ui.components.BigButton
import com.lightworldtech.tobiassistant.ui.components.StatusAnnouncer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home (TA-001A §4 redesign): greeting, a Continue-reading card for the most
 * recent in-progress document, prominent action cards and recent documents.
 * The whole reading workflow remains reachable without sighted assistance;
 * every action is a large, labelled control.
 */
@Composable
fun HomeScreen(
    app: TobiApplication,
    onOpenDocument: (Long) -> Unit,
    onScanAndRead: () -> Unit,
    onMyDocuments: () -> Unit,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    onBraille: () -> Unit = {},
    onMagnifier: () -> Unit = {},
    shareIntakeState: com.lightworldtech.tobiassistant.ShareIntake.State =
        com.lightworldtech.tobiassistant.ShareIntake.State.Idle,
    onShareIntakeConsumed: () -> Unit = {}
) {
    val vm: HomeViewModel = viewModel(factory = TobiVmFactory(app))
    val importState by vm.importState.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val documents by app.documents.observeDocuments().collectAsStateWithLifecycle(initialValue = emptyList())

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

    val continueDoc = documents.firstOrNull { it.readingPosition >= 0 && !it.completed }
        ?: documents.firstOrNull()
    val fmt = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Greeting header (§4)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary)
                ) {
                    Box(
                        Modifier
                            .padding(13.dp)
                            .size(15.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.onPrimary)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        stringResource(R.string.home_greeting),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        stringResource(R.string.home_tagline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Continue reading card (§4)
            if (continueDoc != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDocument(continueDoc.id) }
                        .semantics {
                            contentDescription = (app as android.content.Context)
                                .getString(R.string.home_continue_reading) + ": " + continueDoc.title
                        }
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text(
                            stringResource(R.string.home_continue_reading).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            continueDoc.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "${continueDoc.pageCount} pages · ${fmt.format(Date(continueDoc.lastOpenedMs))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Action cards (§4): two prominent actions side by side
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionCard(
                    title = stringResource(R.string.home_scan),
                    body = stringResource(R.string.home_scan_hint),
                    modifier = Modifier.weight(1f),
                    onClick = onScanAndRead
                )
                ActionCard(
                    title = stringResource(R.string.home_open_document),
                    body = stringResource(R.string.home_open_hint),
                    modifier = Modifier.weight(1f),
                    onClick = { pickFiles.launch(arrayOf("image/*", "application/pdf")) }
                )
            }
            BigButton(
                text = stringResource(R.string.home_my_documents),
                description = stringResource(R.string.home_my_documents_hint),
                onClick = onMyDocuments
            )

            // Recent documents (§5 discoverability)
            if (documents.size > 1) {
                Text(
                    stringResource(R.string.home_recent),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .semantics { heading() }
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(documents.take(6), key = { it.id }) { doc ->
                        Card(modifier = Modifier
                            .width(240.dp)
                            .clickable { onOpenDocument(doc.id) }
                            .semantics {
                                contentDescription = (app as android.content.Context)
                                    .getString(R.string.document_open) + ": " + doc.title
                            }) {
                            Column(Modifier.padding(14.dp)) {
                                Text(doc.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(
                                    "${doc.pageCount} pages",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionCard(
                    title = stringResource(R.string.home_settings),
                    body = stringResource(R.string.home_settings_hint),
                    modifier = Modifier.weight(1f),
                    onClick = onSettings
                )
                ActionCard(
                    title = stringResource(R.string.home_help),
                    body = stringResource(R.string.home_help_hint),
                    modifier = Modifier.weight(1f),
                    onClick = onHelp
                )
            }
            // TA-004: Braille editor and learning module
            ActionCard(
                title = stringResource(R.string.home_braille),
                body = stringResource(R.string.home_braille_hint),
                modifier = Modifier.fillMaxWidth(),
                onClick = onBraille
            )
            // TA-011 Access (low vision): camera magnifier
            ActionCard(
                title = stringResource(R.string.home_magnifier),
                body = stringResource(R.string.home_magnifier_hint),
                modifier = Modifier.fillMaxWidth(),
                onClick = onMagnifier
            )

            if (statusText.isNotEmpty()) {
                StatusAnnouncer(message = statusText, settings = settings, speaker = app.speaker)
                // P0-03: cooperative cancellation — visible while an import
                // is running, announced for screen readers.
                val busy = importState is ImportState.Working ||
                    shareIntakeState is com.lightworldtech.tobiassistant.ShareIntake.State.Working
                if (busy) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Button(onClick = { vm.cancelImport() }) {
                            Text(stringResource(R.string.import_cancel))
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.settings_about_text, com.lightworldtech.tobiassistant.BuildConfig.VERSION_NAME ?: "0.1.0"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Compact labelled action card used on Home (§4). */
@Composable
private fun ActionCard(title: String, body: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier
            .height(140.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$title. $body" }
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
