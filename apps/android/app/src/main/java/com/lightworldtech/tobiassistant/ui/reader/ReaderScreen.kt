package com.lightworldtech.tobiassistant.ui.reader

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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.domain.FlatParagraph
import com.lightworldtech.tobiassistant.domain.SentenceIndex
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.ui.components.BigButton
import com.lightworldtech.tobiassistant.ui.components.StatusAnnouncer
import com.lightworldtech.tobiassistant.ui.theme.HighlightYellow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A paragraph plus the global range of its sentences. */
private data class ParaItem(val flat: FlatParagraph, val firstSentence: Int, val sentenceCount: Int)

/**
 * The reading experience: synchronized text + speech, sentence/paragraph/page
 * navigation, search, bookmarks, exports and sharing — every control labelled
 * for TalkBack, in a layout that works without any vision.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(app: TobiApplication, documentId: Long, onBack: () -> Unit) {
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
            val first = sentences.indexOfParagraph(flat)
            val count = sentences.sentences.count {
                it.pageIndex == flat.pageIndex && it.paragraphIndex == flat.paragraphIndex
            }
            ParaItem(flat, first, count)
        }
    }

    val listState = rememberLazyListState()

    // Keep the spoken sentence visible; announce low-confidence pages (P0-6).
    LaunchedEffect(state.sentenceIndex, items.size) {
        if (items.isEmpty()) return@LaunchedEffect
        val target = items.indexOfFirst { item ->
            state.sentenceIndex >= item.firstSentence && state.sentenceIndex < item.firstSentence + item.sentenceCount
        }.let { if (it >= 0) it else 0 }
        listState.animateScrollToItem(target)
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
                    IconButton(onClick = { showSearch = !showSearch; vm.clearSearch() }) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.reader_search))
                    }
                    IconButton(onClick = { vm.addBookmarkAtCurrentPosition() }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.reader_add_bookmark))
                    }
                    IconButton(onClick = { showBookmarks = true }) {
                        Icon(Icons.Filled.List, contentDescription = stringResource(R.string.reader_bookmarks))
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.reader_export))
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
            if (doc == null) {
                Text(
                    stringResource(R.string.error_generic),
                    Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(items, key = { _, item -> "${item.flat.pageIndex}-${item.flat.paragraphIndex}" }) { index, item ->
                        ParagraphRow(item = item, currentSentence = state.sentenceIndex, isLast = index == items.lastIndex)
                    }
                    item {
                        Text(
                            positionText,
                            Modifier.fillMaxWidth().padding(16.dp),
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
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

    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text(stringResource(R.string.reader_export)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

/** One paragraph with the current sentence highlighted. */
@Composable
private fun ParagraphRow(item: ParaItem, currentSentence: Int, isLast: Boolean) {
    val paragraphText: AnnotatedString = remember(item, currentSentence) {
        val parts = TextSegmenter.splitSentences(item.flat.text)
        buildAnnotatedString {
            var first = true
            for ((i, sentence) in parts.withIndex()) {
                if (!first) append(' ')
                first = false
                if (item.firstSentence + i == currentSentence) {
                    withStyle(SpanStyle(background = HighlightYellow, fontWeight = FontWeight.Bold)) {
                        append(sentence)
                    }
                } else {
                    append(sentence)
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        if (item.flat.paragraphIndex == 0) {
            Text(
                "Page ${item.flat.pageIndex + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        Text(
            text = paragraphText,
            style = MaterialTheme.typography.bodyLarge
        )
        if (isLast) Spacer(Modifier.height(24.dp))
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
                        // Pause glyph drawn from primitives (no extended icon dep).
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
