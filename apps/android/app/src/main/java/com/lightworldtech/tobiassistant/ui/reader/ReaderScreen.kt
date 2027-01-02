package com.lightworldtech.tobiassistant.ui.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.domain.PageVision
import com.lightworldtech.tobiassistant.domain.DocumentInsights
import com.lightworldtech.tobiassistant.domain.DocumentInsightReport
import com.lightworldtech.tobiassistant.domain.TobiDocument
import com.lightworldtech.tobiassistant.domain.BlockKind
import com.lightworldtech.tobiassistant.domain.FlatParagraph
import com.lightworldtech.tobiassistant.domain.SentenceIndex
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.ui.components.BigButton
import com.lightworldtech.tobiassistant.ui.components.StatusAnnouncer
import com.lightworldtech.tobiassistant.ui.theme.sentenceHighlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.DisposableEffect
import com.lightworldtech.tobiassistant.domain.voice.VoiceCommandId
import com.lightworldtech.tobiassistant.domain.voice.VoiceContext
import com.lightworldtech.tobiassistant.voice.PushToTalkController

/** A paragraph plus the global range of its sentences and its layout kind. */
private data class ParaItem(
    val flat: FlatParagraph,
    val firstSentence: Int,
    val sentenceCount: Int,
    val kind: BlockKind
)

/**
 * The reading experience (TA-001A §1/§3/§4): two synchronized viewing modes,
 * sentence-accurate smooth auto-scrolling (Follow Reading, on by default,
 * never stealing focus), navigation, search, bookmarks, exports, sharing and
 * in-place Reprocess — every control labelled for TalkBack.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(app: TobiApplication, documentId: Long, onBack: () -> Unit, onGoHome: () -> Unit = onBack, onOpenSettings: () -> Unit = onBack, onOpenHelp: () -> Unit = onBack, onOpenBraille: () -> Unit = onBack) {
    val vm: ReaderViewModel = viewModel(
        key = "reader-$documentId",
        factory = ReaderVmFactory(app, documentId)
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var showSearch by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showInsights by remember(documentId) { mutableStateOf(false) }

    val exportTextLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> if (uri != null) vm.exportText(uri) { } }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri -> if (uri != null) vm.exportPdf(uri) { } }

    val shareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { }

    val doc = state.document

    val sentences = remember(doc) {
        doc?.let { TextSegmenter.buildSentenceIndex(it) } ?: SentenceIndex(emptyList())
    }

    val items = remember(doc, sentences) {
        if (doc == null) emptyList()
        else doc.flatParagraphs.map { flat ->
            val page = doc.pages.getOrNull(flat.pageIndex)
            val block = page?.blocks?.firstOrNull {
                it.kind != BlockKind.PAGE_NUMBER && it.text.trim() == flat.text.trim()
            }
            val first = sentences.indexOfParagraph(flat)
            val count = sentences.sentences.count {
                it.pageIndex == flat.pageIndex && it.paragraphIndex == flat.paragraphIndex
            }
            ParaItem(flat, first, count, block?.kind ?: BlockKind.PARAGRAPH)
        }
    }

    val listState = rememberLazyListState()

    // §3: sentence-accurate scrolling. Each paragraph reports the y-offset of
    // its sentences through onTextLayout; Follow Reading scrolls the LIST so
    // the spoken sentence stays in view (never stealing focus).
    val sentenceYOffsets = remember(doc) { mutableMapOf<Pair<Int, Int>, List<Int>>() }

    LaunchedEffect(state.sentenceIndex, items.size, state.followReading, state.viewingMode) {
        if (items.isEmpty() || !state.followReading || state.viewingMode != ViewingMode.READING) return@LaunchedEffect
        val targetItem = items.indexOfFirst { item ->
            state.sentenceIndex >= item.firstSentence && state.sentenceIndex < item.firstSentence + item.sentenceCount
        }.let { if (it >= 0) it else 0 }
        val item = items.getOrNull(targetItem) ?: return@LaunchedEffect
        val sentenceInParagraph = (state.sentenceIndex - item.firstSentence).coerceAtLeast(0)
        val yInItem = sentenceYOffsets[item.flat.pageIndex to item.flat.paragraphIndex]
            ?.getOrNull(sentenceInParagraph) ?: 0
        val viewport = listState.layoutInfo.viewportSize.height
        val anchor = (viewport * 0.35f).toInt()
        val offset = (yInItem - anchor).coerceAtLeast(0)
        if (listState.firstVisibleItemIndex != targetItem || offset > 0) {
            try {
                listState.animateScrollToItem(targetItem, offset)
            } catch (_: Exception) {
                // layout changed mid-animation; the next effect run retries
            }
        }
        vm.announceLowConfidenceIfNeeded()
    }

    val currentPage = sentences.at(state.sentenceIndex)?.pageIndex ?: 0
    val positionText = if (doc != null) {
        (app as android.content.Context).getString(R.string.reader_position, currentPage + 1, doc.pageCount)
    } else ""

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(doc?.title ?: "", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    // §1: synchronized switch between the two viewing modes.
                    if (doc?.pageCount ?: 0 > 0) {
                        TextButton(onClick = {
                            vm.setViewingMode(
                                if (state.viewingMode == ViewingMode.READING) ViewingMode.ORIGINAL
                                else ViewingMode.READING
                            )
                        }) {
                            Text(
                                stringResource(
                                    if (state.viewingMode == ViewingMode.READING) R.string.view_mode_original
                                    else R.string.view_mode_reading
                                ),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    IconButton(onClick = { showSearch = !showSearch; vm.clearSearch() }) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.reader_search))
                    }
                    IconButton(onClick = { vm.addBookmarkAtCurrentPosition() }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.reader_add_bookmark))
                    }
                    // TA-006: push-to-talk voice commands — Tobi listens only while this is held.
                    val voice = remember { PushToTalkController(app) }
                    DisposableEffect(Unit) { onDispose { voice.dispose() } }
                    // TA-MASTER-004 P0-1: leaving the screen or sending the app to the background
                    // closes the microphone and discards the unfinished utterance.
                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner, voice) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> voice.cancel()
                                else -> {}
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    // TA-MASTER-004 P0-3: a destructive voice confirmation is bound to this document.
                    val voiceDocument = VoiceContext(documentId.toString())
                    var wasPlayingBeforeTalk by remember { mutableStateOf(false) }
                    val scope = rememberCoroutineScope()
                    voice.duck = {
                        wasPlayingBeforeTalk = state.isPlaying
                        if (wasPlayingBeforeTalk) vm.playPause()
                    }
                    voice.unduck = { if (wasPlayingBeforeTalk) vm.playPause() }
                    voice.onStatus = { message -> vm.sayStatus(message) }
                    voice.onIntent = { intent ->
                        intent.spokenReply?.takeIf { it.isNotBlank() }?.let { app.speaker.speakAnnouncement(it, interrupt = true) }
                        when (intent.command) {
                            VoiceCommandId.READ_ALOUD, VoiceCommandId.RESUME -> if (!state.isPlaying) vm.playPause()
                            VoiceCommandId.PAUSE -> if (state.isPlaying) vm.playPause()
                            VoiceCommandId.STOP_READING -> vm.stop()
                            VoiceCommandId.NEXT_SENTENCE -> vm.nextSentence()
                            VoiceCommandId.PREVIOUS_SENTENCE -> vm.previousSentence()
                            VoiceCommandId.NEXT_PARAGRAPH -> vm.nextParagraph()
                            VoiceCommandId.PREVIOUS_PARAGRAPH -> vm.previousParagraph()
                            VoiceCommandId.NEXT_PAGE -> vm.nextPage()
                            VoiceCommandId.PREVIOUS_PAGE -> vm.previousPage()
                            VoiceCommandId.GO_TO_PAGE, VoiceCommandId.READ_PAGE -> {
                                val page = intent.argument?.toIntOrNull() ?: 0
                                val pages = doc?.pageCount ?: 0
                                if (vm.goToPage(page)) {
                                    if (intent.command == VoiceCommandId.READ_PAGE && !state.isPlaying) vm.playPause()
                                } else app.speaker.speakAnnouncement(app.getString(R.string.voice_no_such_page, page, pages), interrupt = true)
                            }
                            VoiceCommandId.SEARCH -> { showSearch = true; intent.argument?.let(vm::search) }
                            VoiceCommandId.REPEAT -> { vm.jumpTo(state.sentenceIndex); if (!state.isPlaying) vm.playPause() }
                            VoiceCommandId.SPEAK_FASTER, VoiceCommandId.SPEAK_SLOWER -> {
                                val delta = if (intent.command == VoiceCommandId.SPEAK_FASTER) 0.15f else -0.15f
                                app.settings.update { it.copy(speechRate = (it.speechRate + delta).coerceIn(0.5f, 3.0f)) }
                                app.speaker.speakAnnouncement(app.getString(R.string.voice_speed, app.settings.settings.value.speechRate), interrupt = true)
                            }
                            VoiceCommandId.GO_HOME -> onGoHome()
                            VoiceCommandId.OPEN_DOCUMENTS -> onBack()
                            VoiceCommandId.OPEN_SETTINGS -> onOpenSettings()
                            VoiceCommandId.OPEN_HELP -> onOpenHelp()
                            VoiceCommandId.OPEN_BRAILLE -> onOpenBraille()
                            VoiceCommandId.MUTE_SCREEN_READER -> { app.speaker.stop(); app.speaker.speakAnnouncement(app.getString(R.string.voice_muted_screen), interrupt = true) }
                            VoiceCommandId.STOP_SCREEN_READER -> {
                                app.speaker.speakAnnouncement(app.getString(R.string.voice_stop_screen_hint), interrupt = true)
                                com.lightworldtech.tobiassistant.ui.settings.openAccessibilitySettings(app)
                            }
                            VoiceCommandId.DELETE_DOCUMENT -> if (voice.engine.isConfirmationValidFor(intent, voiceDocument)) scope.launch {
                                app.documents.deleteDocument(documentId)
                                onBack()
                            }
                            VoiceCommandId.DELETE_ALL_DATA -> vm.sayStatus(app.getString(R.string.voice_bulk_delete_disabled))
                            else -> {}
                        }
                    }
                    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                        // The finger is no longer on the button after the permission dialog: the
                        // microphone is never opened without a hold (TA-MASTER-004 P0-1).
                        if (granted) vm.sayStatus(app.getString(R.string.voice_permission_granted))
                        else vm.sayStatus(app.getString(R.string.voice_no_permission))
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = app.getString(R.string.voice_hold_to_talk) }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown()
                                    if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) voice.startListening(voiceDocument)
                                    else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                    waitForUpOrCancellation()
                                    voice.stopListening()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = if (voice.isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(onClick = { showBookmarks = true }) {
                        Icon(Icons.Filled.List, contentDescription = stringResource(R.string.reader_bookmarks))
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.reader_export))
                    }
                }
            )
        },
        bottomBar = {
            ReaderControls(
                vm = vm,
                state = state,
                settings = settings,
                app = app,
                positionText = positionText
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (showSearch) {
                SearchPanel(vm = vm, state = state, onClose = { showSearch = false })
            }
            if (state.statusMessage.isNotEmpty()) {
                StatusAnnouncer(message = state.statusMessage, settings = settings, speaker = app.speaker)
            }
            when {
                doc == null -> Text(
                    stringResource(R.string.error_generic),
                    Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge
                )
                // §1: the two synchronized viewing modes
                state.viewingMode == ViewingMode.ORIGINAL -> OriginalPageView(
                    app = app,
                    documentId = documentId,
                    doc = doc,
                    page = currentPage,
                    sentenceText = sentences.at(state.sentenceIndex)?.text ?: "",
                    followPage = { vm.jumpTo(sentences.firstOfPage(it)) },
                    onDescribe = vm::stop
                )
                else -> ReadingListView(
                    items = items,
                    state = state,
                    settings = settings,
                    sentenceYOffsets = sentenceYOffsets,
                    listState = listState
                )
            }
        }
    }

    // ---- Dialogs -----------------------------------------------------------

    if (showBookmarks) {
        AlertDialog(
            onDismissRequest = { showBookmarks = false },
            title = { Text(stringResource(R.string.reader_bookmarks)) },
            text = {
                if (bookmarks.isEmpty()) {
                    Text(stringResource(R.string.bookmarks_empty))
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        bookmarks.forEach { bookmark ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = "p. ${bookmark.pageIndex + 1}: ${bookmark.label}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            vm.jumpTo(bookmark.globalSentenceIndex)
                                            showBookmarks = false
                                        }
                                )
                                IconButton(onClick = { vm.deleteBookmark(bookmark.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.bookmark_delete))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBookmarks = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }

    if (showInsights && doc != null) {
        DocumentInsightsDialog(doc, sentences, onClose = { showInsights = false }, onJump = { index ->
            showInsights = false; vm.jumpTo(index)
        })
    }

    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text(stringResource(R.string.reader_export)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (doc != null) {
                        BigButton(text = stringResource(R.string.reader_insights), description = stringResource(R.string.reader_insights),
                            onClick = { showMenu = false; vm.stop(); showInsights = true })
                    }
                    // §3: Follow Reading toggle + Return to position
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(R.string.reader_follow_reading),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Checkbox(
                            checked = state.followReading,
                            onCheckedChange = { vm.setFollowReading(it) }
                        )
                    }
                    BigButton(
                        text = stringResource(R.string.reader_return_to_position),
                        description = stringResource(R.string.reader_return_to_position),
                        onClick = {
                            showMenu = false
                            if (state.viewingMode == ViewingMode.READING) {
                                vm.setFollowReading(true)
                            } else {
                                vm.setViewingMode(ViewingMode.ORIGINAL)
                            }
                        }
                    )
                    // §1: Reprocess Document — standard, and the P0-03
                    // user-selectable OCR option for unreliable text layers
                    BigButton(
                        text = stringResource(R.string.reprocess_title),
                        description = stringResource(R.string.reprocess_hint),
                        enabled = !state.isReprocessing,
                        onClick = {
                            showMenu = false
                            vm.reprocess(forceOcr = false)
                        }
                    )
                    if (doc != null) {
                        BigButton(
                            text = stringResource(R.string.reprocess_force_ocr),
                            description = stringResource(R.string.reprocess_force_ocr_hint),
                            enabled = !state.isReprocessing,
                            onClick = {
                                showMenu = false
                                vm.reprocess(forceOcr = true)
                            }
                        )
                    }
                    BigButton(
                        text = stringResource(R.string.reader_export_text),
                        description = stringResource(R.string.reader_export_text),
                        onClick = {
                            showMenu = false
                            val name = safeFileName(doc?.title).ifEmpty { "document" }
                            exportTextLauncher.launch("$name.txt")
                        }
                    )
                    BigButton(
                        text = stringResource(R.string.reader_export_pdf),
                        description = stringResource(R.string.reader_export_pdf),
                        onClick = {
                            showMenu = false
                            val name = safeFileName(doc?.title).ifEmpty { "document" }
                            exportPdfLauncher.launch("$name.pdf")
                        }
                    )
                    BigButton(
                        text = stringResource(R.string.reader_share),
                        description = stringResource(R.string.reader_share),
                        onClick = {
                            showMenu = false
                            scope.launch(Dispatchers.IO) {
                                val intent = vm.buildShareIntent()
                                if (intent != null) {
                                    withContext(Dispatchers.Main) {
                                        shareLauncher.launch(
                                            android.content.Intent.createChooser(intent, null)
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showMenu = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }
}

private fun safeFileName(title: String?): String =
    (title ?: "").replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(40)

/** §1 Accessible Reading View: structured text with heading styles and the
 * active sentence highlighted WITHOUT changing its weight (no layout shift). */
@Composable
private fun ReadingListView(
    items: List<ParaItem>,
    state: ReaderUiState,
    settings: com.lightworldtech.tobiassistant.data.repository.TobiSettings,
    sentenceYOffsets: MutableMap<Pair<Int, Int>, List<Int>>,
    listState: androidx.compose.foundation.lazy.LazyListState
) {
    // Reading typography from settings (§1: font family/size/line spacing).
    val family = when (settings.readerFontFamily) {
        "Serif" -> FontFamily.Serif
        "Monospace" -> FontFamily.Monospace
        else -> FontFamily.SansSerif
    }
    val baseBody = MaterialTheme.typography.bodyLarge
    val bodyStyle = baseBody.copy(
        fontFamily = family,
        fontSize = baseBody.fontSize * settings.readerFontScale,
        lineHeight = baseBody.lineHeight * settings.readerFontScale * settings.readerLineSpacing
    )
    val headingStyle = bodyStyle.copy(
        fontSize = bodyStyle.fontSize * 1.25f,
        fontWeight = FontWeight.Bold
    )
    val listStyle = bodyStyle.copy(fontSize = bodyStyle.fontSize * 0.95f)

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(items, key = { _, item -> "${item.flat.pageIndex}-${item.flat.paragraphIndex}" }) { index, item ->
            ParagraphRow(
                item = item,
                currentSentence = state.sentenceIndex,
                isLast = index == items.lastIndex,
                bodyStyle = bodyStyle,
                headingStyle = headingStyle,
                listStyle = listStyle,
                onSentenceLayouts = { ys ->
                    sentenceYOffsets[item.flat.pageIndex to item.flat.paragraphIndex] = ys
                }
            )
        }
        item {
            Text(
                "End of document",
                Modifier.fillMaxWidth().padding(16.dp),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** One paragraph with the current sentence highlighted (weight untouched). */
@Composable
private fun ParagraphRow(
    item: ParaItem,
    currentSentence: Int,
    isLast: Boolean,
    bodyStyle: androidx.compose.ui.text.TextStyle,
    headingStyle: androidx.compose.ui.text.TextStyle,
    listStyle: androidx.compose.ui.text.TextStyle,
    onSentenceLayouts: (List<Int>) -> Unit
) {
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val highlightColor = MaterialTheme.colorScheme.sentenceHighlight

    val paragraphText: AnnotatedString = remember(item, currentSentence, highlightColor) {
        val parts = TextSegmenter.splitSentences(item.flat.text)
        buildAnnotatedString {
            var first = true
            for ((i, sentence) in parts.withIndex()) {
                if (!first) append(' ')
                first = false
                if (item.firstSentence + i == currentSentence) {
                    // §1/§3: background highlight ONLY — never a weight change
                    // or layout shift.
                    withStyle(SpanStyle(background = highlightColor)) {
                        append(sentence)
                    }
                } else {
                    append(sentence)
                }
            }
        }
    }

    // §3: report each sentence's y-offset within this paragraph item so the
    // screen can scroll sentence-accurately, including inside long paragraphs.
    LaunchedEffect(layoutResult, item) {
        val layout = layoutResult ?: return@LaunchedEffect
        val parts = TextSegmenter.splitSentences(item.flat.text)
        val offsets = mutableListOf<Int>()
        var cursor = 0
        for (sentence in parts) {
            val line = layout.getLineForOffset(cursor.coerceAtMost(layout.layoutInput.text.length - 1).coerceAtLeast(0))
            offsets.add(layout.getLineTop(line).toInt())
            cursor += sentence.length + 1
        }
        onSentenceLayouts(offsets)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(
                start = if (item.kind == BlockKind.LIST_ITEM) 32.dp else 20.dp,
                end = 20.dp,
                top = 6.dp,
                bottom = 6.dp
            )
    ) {
        if (item.flat.paragraphIndex == 0) {
            Text(
                "Page ${item.flat.pageIndex + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(bottom = 6.dp)
                    .semantics { heading() }
            )
        }
        Text(
            text = paragraphText,
            style = when (item.kind) {
                BlockKind.HEADING -> headingStyle
                BlockKind.LIST_ITEM -> listStyle
                else -> bodyStyle
            },
            onTextLayout = { layoutResult = it },
            modifier = Modifier.semantics {
                if (item.kind == BlockKind.HEADING) heading()
            }
        )
        if (isLast) Spacer(Modifier.height(24.dp))
    }
}

/**
 * §1 Original View: the faithfully rendered original page (PDF or photo)
 * with pinch/button zoom and a translucent highlight overlay over the
 * reading region whenever line coordinates exist.
 */
@Composable
private fun OriginalPageView(
    app: TobiApplication,
    documentId: Long,
    doc: com.lightworldtech.tobiassistant.domain.TobiDocument,
    page: Int,
    sentenceText: String,
    followPage: (Int) -> Unit,
    onDescribe: () -> Unit
) {
    var bitmap by remember(doc.id, page) { mutableStateOf<Bitmap?>(null) }
    var scale by remember(doc.id) { mutableStateOf(1f) }
    var pageDisplayed by remember(doc.id) { mutableStateOf(page) }
    var renderedPage by remember(doc.id, page) { mutableStateOf<Int?>(null) }
    var appearance by remember(doc.id) { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current

    // Keep the displayed page in sync with the spoken position.
    LaunchedEffect(page) {
        if (page != pageDisplayed) {
            pageDisplayed = page
            scale = 1f
        }
    }

    LaunchedEffect(doc.id, pageDisplayed) {
        val requested = pageDisplayed
        renderedPage = null
        appearance = null
        bitmap = null
        bitmap = withContext(Dispatchers.IO) { renderOriginalPage(app, documentId, doc, requested) }
        if (bitmap != null) renderedPage = requested
    }

    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
        ) {
            val bmp = bitmap
            if (bmp != null) {
                val lines = doc.pages.getOrNull(pageDisplayed)?.lines ?: emptyList()
                val pw = lines.maxOfOrNull { it.x + it.width }?.takeIf { it > 0 } ?: 595.0
                val ph = lines.maxOfOrNull { it.top + it.height }?.takeIf { it > 0 } ?: 842.0
                val sx = bmp.width / pw
                val sy = bmp.height / ph

                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
                        .fillMaxWidth()
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = (app as android.content.Context)
                            .getString(R.string.original_view_page_image) + " ${pageDisplayed + 1}",
                        modifier = Modifier
                            .fillMaxSize()
                            .align(Alignment.TopCenter)
                            .graphicsLayerScaleCompat(scale)
                    )
                    // §1: highlight overlay over the current reading region —
                    // drawn on the same scale as the image.
                    if (lines.isNotEmpty() && sentenceText.isNotBlank()) {
                        androidx.compose.foundation.Canvas(
                            Modifier
                                .matchParentSize()
                                .graphicsLayerScaleCompat(scale)
                        ) {
                            val target = sentenceText.trim()
                            lines.forEach { line ->
                                val normalized = line.text.trim()
                                if (normalized.isEmpty()) return@forEach
                                val overlaps = normalized.contains(target) || target.contains(normalized)
                                if (!overlaps) return@forEach
                                drawRoundRect(
                                    color = Color(0xFFFFD166).copy(alpha = 0.35f),
                                    topLeft = androidx.compose.ui.geometry.Offset(
                                        (line.x * sx).toFloat(),
                                        (line.top * sy).toFloat()
                                    ),
                                    size = androidx.compose.ui.geometry.Size(
                                        (line.width * sx).toFloat(),
                                        (line.height * sy).toFloat()
                                    ),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f)
                                )
                                drawRoundRect(
                                    color = Color(0xFFE6A800),
                                    topLeft = androidx.compose.ui.geometry.Offset(
                                        (line.x * sx).toFloat(),
                                        (line.top * sy).toFloat()
                                    ),
                                    size = androidx.compose.ui.geometry.Size(
                                        (line.width * sx).toFloat(),
                                        (line.height * sy).toFloat()
                                    ),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
                                    style = Stroke(width = 2f)
                                )
                            }
                        }
                    }
                }
            } else {
                Text(
                    stringResource(R.string.error_generic),
                    Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        BigButton(text = stringResource(R.string.original_view_appearance), description = stringResource(R.string.original_view_appearance),
            enabled = bitmap != null && renderedPage == pageDisplayed,
            onClick = {
                val displayed = bitmap
                if (displayed != null && renderedPage == pageDisplayed) {
                    onDescribe()
                    try {
                        val rows = minOf(32, displayed.height)
                        val columns = minOf(32, displayed.width)
                        val pixels = IntArray(rows * columns) { pos ->
                            val x = pos % columns; val y = pos / columns
                            displayed.getPixel(((2L*x+1)*displayed.width/(2L*columns)).toInt(), ((2L*y+1)*displayed.height/(2L*rows)).toInt())
                        }
                        appearance = context.getString(R.string.original_view_appearance_page, pageDisplayed + 1) + " " +
                            PageVision.analyze(displayed.width, displayed.height, pixels).describe()
                    } catch (_: Exception) { appearance = context.getString(R.string.original_view_appearance_unavailable) }
                    appearance?.let { app.speaker.speakAnnouncement(it, interrupt = true) }
                }
            })
        // Accessible zoom + page navigation controls (§1).
        Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { if (pageDisplayed > 0) followPage(pageDisplayed - 1) }) {
                    Text(stringResource(R.string.reader_previous_page))
                }
                Text(
                    "Page ${pageDisplayed + 1} of ${doc.pageCount}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
                TextButton(
                    onClick = { if (pageDisplayed + 1 < doc.pageCount) followPage(pageDisplayed + 1) }
                ) {
                    Text(stringResource(R.string.reader_next_page))
                }
                TextButton(onClick = { scale = (scale * 1.25f).coerceAtMost(5f) }) {
                    Text(stringResource(R.string.original_view_zoom_in))
                }
                TextButton(onClick = { scale = (scale / 1.25f).coerceAtLeast(1f) }) {
                    Text(stringResource(R.string.original_view_zoom_out))
                }
                TextButton(onClick = { scale = 1f }) {
                    Text(stringResource(R.string.original_view_zoom_reset))
                }
            }
        }
    }
    appearance?.let { description ->
        AlertDialog(onDismissRequest = { appearance = null },
            title = { Text(stringResource(R.string.original_view_appearance)) },
            text = { Text(description, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { appearance = null }) { Text(stringResource(R.string.action_close)) } })
    }
}

/** Small helper so the overlay scales exactly like the image. */
private fun Modifier.graphicsLayerScaleCompat(scale: Float): Modifier = this.scale(scale)

/**
 * Renders the UNTOUCHED original page (P0-02): PDFium for PDFs
 * (original.pdf), and for image/camera documents the preserved original-N
 * file — never the contrast-enhanced page-N.jpg approximation.
 */
private fun renderOriginalPage(
    app: TobiApplication,
    documentId: Long,
    doc: com.lightworldtech.tobiassistant.domain.TobiDocument,
    page: Int
): Bitmap? {
    return try {
        val dir = app.documents.documentDir(documentId)
        val original = File(dir, "original.pdf")
        val storedImage = doc.pages.getOrNull(page)?.imageFile
        if (original.exists()) {
            ParcelFileDescriptor.open(original, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    if (page >= renderer.pageCount) return null
                    renderer.openPage(page).use { p ->
                        val scale = (1600f / maxOf(p.width, p.height)).coerceAtLeast(1f)
                        val width = (p.width * scale).toInt()
                        val height = (p.height * scale).toInt()
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } else {
            // image/camera documents: prefer the preserved ORIGINAL file;
            // fall back to the processed page image only when it is missing
            val originalImage = File(dir, "original-$page")
            val file = when {
                originalImage.exists() -> originalImage
                storedImage != null && File(storedImage).exists() -> File(storedImage)
                else -> null
            }
            file?.let {
                android.graphics.BitmapFactory.decodeFile(
                    it.absolutePath,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = 1 }
                )
            }
        }
    } catch (_: Exception) {
        null
    }
}

/** Play/pause + sentence/paragraph/page navigation, all above 56dp targets. */
@Composable
private fun ReaderControls(
    vm: ReaderViewModel,
    state: ReaderUiState,
    settings: com.lightworldtech.tobiassistant.data.repository.TobiSettings,
    app: TobiApplication,
    positionText: String
) {
    val context = app as android.content.Context
    Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                NavButton("«", context.getString(R.string.reader_previous_page)) { vm.previousPage() }
                NavButton("‹¶", context.getString(R.string.reader_previous_paragraph)) { vm.previousParagraph() }
                NavButton("‹", context.getString(R.string.reader_previous_sentence)) { vm.previousSentence() }

                // Big primary play/pause control.
                val playDescription = if (state.isPlaying) context.getString(R.string.reader_pause)
                else context.getString(R.string.reader_play)
                IconButton(
                    onClick = { vm.playPause() },
                    modifier = Modifier
                        .size(76.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .semantics { contentDescription = playDescription }
                ) {
                    if (state.isPlaying) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                Modifier.size(9.dp, 30.dp)
                                    .background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(2.dp))
                            )
                            Box(
                                Modifier.size(9.dp, 30.dp)
                                    .background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(2.dp))
                            )
                        }
                    } else {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                NavButton("›", context.getString(R.string.reader_next_sentence)) { vm.nextSentence() }
                NavButton("¶›", context.getString(R.string.reader_next_paragraph)) { vm.nextParagraph() }
                NavButton("»", context.getString(R.string.reader_next_page)) { vm.nextPage() }
            }
            Text(
                positionText,
                Modifier.fillMaxWidth().padding(top = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // Live reading-speed control.
            val speedDescription = context.getString(R.string.settings_reading_speed)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(speedDescription, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = settings.speechRate,
                    onValueChange = { rate ->
                        app.settings.update { it.copy(speechRate = rate) }
                        app.speaker.applySettings(rate, settings.pitch, settings.voiceName)
                    },
                    valueRange = 0.5f..3f,
                    modifier = Modifier.weight(1f).semantics { contentDescription = speedDescription }
                )
                Text("%.1fx".format(settings.speechRate), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun NavButton(label: String, description: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .height(56.dp)
            .semantics { contentDescription = description }
    ) {
        Text(label, style = MaterialTheme.typography.titleLarge)
    }
}

/** Source excerpts are calculated locally and always show their reading location. */
@Composable
private fun DocumentInsightsDialog(doc: TobiDocument, index: SentenceIndex, onClose: () -> Unit, onJump: (Int) -> Unit) {
    var query by remember(doc) { mutableStateOf("") }
    var report by remember(doc) { mutableStateOf<DocumentInsightReport?>(null) }
    var status by remember(doc) { mutableStateOf("") }
    var loading by remember(doc) { mutableStateOf(false) }
    var revision by remember(doc) { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    fun run(overview: Boolean) {
        val currentRevision = ++revision
        val captured = query
        report = null
        loading = true
        status = context.getString(R.string.reader_insights_loading)
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    if (overview) DocumentInsights.overview(doc, index) else DocumentInsights.find(doc, index, captured)
                }
                if (currentRevision == revision) {
                    report = result
                    status = context.getString(R.string.reader_insights_status, result.items.size, result.totalPages, result.unreadablePages, result.lowConfidencePages) +
                        " " + context.getString(if (overview) R.string.reader_insights_sample else R.string.reader_insights_matches) +
                        (if (result.items.isEmpty()) " " + context.getString(R.string.reader_insights_no_matches) else "")
                }
            } catch (e: IllegalArgumentException) { if (currentRevision == revision) status = e.message.orEmpty() }
            finally { loading = false }
        }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.reader_insights)) }, text = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.reader_insights_intro))
            OutlinedTextField(value = query, onValueChange = { query = it; revision++; report = null; status = "" },
                label = { Text(stringResource(R.string.reader_insights_query)) }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            BigButton(text = stringResource(R.string.reader_insights_find), description = stringResource(R.string.reader_insights_find), enabled = !loading, onClick = { run(false) })
            BigButton(text = stringResource(R.string.reader_insights_overview), description = stringResource(R.string.reader_insights_overview), enabled = !loading, onClick = { run(true) })
            if (status.isNotEmpty()) Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            report?.items?.forEach { excerpt ->
                val location = stringResource(R.string.reader_insights_location, excerpt.pageIndex + 1, excerpt.paragraphIndex + 1)
                Text(location, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (excerpt.lowConfidence) Text(stringResource(R.string.reader_insights_low_confidence), color = MaterialTheme.colorScheme.error)
                if (excerpt.queryTerms > 0) Text(stringResource(R.string.reader_insights_term_count, excerpt.matchedTerms, excerpt.queryTerms))
                Text(excerpt.text)
                BigButton(text = stringResource(R.string.reader_insights_open, excerpt.pageIndex + 1, excerpt.paragraphIndex + 1),
                    description = stringResource(R.string.reader_insights_open, excerpt.pageIndex + 1, excerpt.paragraphIndex + 1),
                    onClick = { onJump(excerpt.globalIndex) })
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } })
}

@Composable
private fun SearchPanel(vm: ReaderViewModel, state: ReaderUiState, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = vm::search,
                label = { Text(stringResource(R.string.search_hint)) },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            IconButton(onClick = { vm.clearSearch(); onClose() }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close))
            }
        }
        if (state.searchQuery.isNotEmpty()) {
            Text(
                if (state.searchHits.isEmpty()) stringResource(R.string.search_no_results)
                else stringResource(R.string.search_results_count, state.searchHits.size, state.searchQuery),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            state.searchHits.take(20).forEach { hit ->
                val snippetStart = hit.matchStart.coerceIn(0, hit.paragraphText.length)
                val snippetEnd = (hit.matchEnd + 30).coerceAtMost(hit.paragraphText.length)
                Text(
                    text = stringResource(R.string.search_result_label, hit.pageIndex + 1, hit.paragraphIndex + 1) + ": " +
                        hit.paragraphText.substring(snippetStart, snippetEnd),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.jumpTo(hit.globalSentenceIndex) }
                        .padding(vertical = 6.dp)
                )
            }
        }
    }
}

/** Factory for the reader ViewModel, keyed to the open document. */
@Suppress("UNCHECKED_CAST")
class ReaderVmFactory(
    private val app: TobiApplication,
    private val documentId: Long
) : androidx.lifecycle.ViewModelProvider.Factory {
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        return ReaderViewModel(app, documentId) as T
    }
}
