package com.lightworldtech.tobiassistant.ui.braille

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.core.content.FileProvider
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.domain.braille.BrailleConversion
import com.lightworldtech.tobiassistant.domain.braille.BrailleConverter
import com.lightworldtech.tobiassistant.domain.braille.BrailleCourse
import com.lightworldtech.tobiassistant.domain.braille.BrailleEditorModel
import com.lightworldtech.tobiassistant.domain.braille.BrailleFileFormats
import com.lightworldtech.tobiassistant.domain.braille.BrailleMode
import com.lightworldtech.tobiassistant.domain.braille.BrailleTranslation
import com.lightworldtech.tobiassistant.domain.braille.BrailleTranslator
import com.lightworldtech.tobiassistant.domain.braille.BrailleTutor
import com.lightworldtech.tobiassistant.domain.braille.LiblouisAssets
import com.lightworldtech.tobiassistant.domain.braille.LiblouisEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * TA-004 Braille on Android: a six-dot editor (dots are toggled with one or
 * more fingers, then committed) and the learning module. Everything shown is
 * produced by the platform-neutral Braille core; nothing here decides what a
 * cell means.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrailleScreen(app: TobiApplication, onBack: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf(BrailleMode.UEB_GRADE1) }
    val editor = remember(mode) { BrailleEditorModel(mode) }
    var status by remember { mutableStateOf("") }

    fun refresh() { revision++ }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.braille_title)) },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = context.getString(R.string.action_back) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )
    }) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text(stringResource(R.string.braille_tab_write)) })
                FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text(stringResource(R.string.braille_tab_learn)) })
                FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text(stringResource(R.string.braille_tab_convert)) })
            }
            if (tab == 0) EditorTab(app, editor, mode, onMode = { if (mode != it) { mode = it; refresh() } }, revision, status, onEdited = ::refresh) { status = it; refresh() }
            else if (tab == 1) LearnTab(app) else ConvertTab(app)
            if (status.isNotEmpty()) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
}

/** Six large dot buttons (Perkins numbering: 1 2 3 on the left, 4 5 6 on the right). */
@Composable
private fun DotKeyboard(dotsDown: Set<Int>, onToggle: (Int) -> Unit, enabled: Boolean, eightDot: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for (side in if (eightDot) listOf(listOf(1, 2, 3, 7), listOf(4, 5, 6, 8)) else listOf(listOf(1, 2, 3), listOf(4, 5, 6))) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                for (dot in side) {
                    val down = dot in dotsDown
                    val label = stringResource(R.string.braille_dot_n, dot)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp)
                            .background(
                                if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(16.dp)
                            )
                            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                            .semantics { contentDescription = label; if (down) selected = true }
                            .clickable(enabled = enabled, role = Role.Button) { onToggle(dot) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (down) "●" else "○",
                            style = MaterialTheme.typography.headlineMedium,
                            color = if (down) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorTab(
    app: TobiApplication,
    editor: BrailleEditorModel,
    mode: BrailleMode,
    onMode: (BrailleMode) -> Unit,
    revision: Int,
    status: String,
    onEdited: () -> Unit,
    setStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var chord by remember(revision) { mutableIntStateOf(0) }
    val translation = remember(editor.textValue, revision, mode) { editor.brailleOfText() }
    val typed = remember(editor.cellsValue, revision, chord) {
        String((editor.cellsValue + if (chord != 0) listOf(chord) else emptyList()).map { BrailleTranslator.toUnicode(it) }.toCharArray())
    }

    Text(stringResource(R.string.braille_mode), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = mode == BrailleMode.UEB_GRADE1, onClick = { onMode(BrailleMode.UEB_GRADE1) }, label = { Text(stringResource(R.string.braille_mode_ueb)) })
        FilterChip(selected = mode == BrailleMode.COMPUTER_8_DOT, onClick = { onMode(BrailleMode.COMPUTER_8_DOT) }, label = { Text(stringResource(R.string.braille_mode_computer)) })
    }

    Text(
        typed.ifEmpty { stringResource(R.string.braille_nothing_typed) },
        style = MaterialTheme.typography.displayMedium,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = typed.ifEmpty { "" } }
    )
    Text(
        stringResource(R.string.braille_print_reading) + " " + editor.textValue.ifEmpty { "—" },
        style = MaterialTheme.typography.bodyLarge
    )
    if (!translation.isComplete) {
        Text(
            stringResource(R.string.braille_unmapped, translation.unmapped.joinToString(" ") { it.toString() }),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }

    DotKeyboard(dotsDown = (1..8).filter { chord and (1 shl (it - 1)) != 0 }.toSet(), onToggle = { dot ->
        chord = chord xor (1 shl (dot - 1))
    }, enabled = true, eightDot = mode == BrailleMode.COMPUTER_8_DOT)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = {
            for (d in 1..8) if (chord and (1 shl (d - 1)) != 0) editor.pressDot(d)
            val print = editor.commit()
            chord = 0
            onEdited()
            if (print.isNotBlank()) app.speaker.speakAnnouncement(context.getString(R.string.braille_spoke, print), interrupt = true)
        }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.braille_commit), style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = { editor.backspace(); onEdited(); app.speaker.speakAnnouncement(context.getString(R.string.braille_deleted), interrupt = true) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.braille_backspace))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = { editor.clear(); chord = 0; setStatus(context.getString(R.string.braille_cleared)) }) {
            Text(stringResource(R.string.braille_clear))
        }
        TextButton(onClick = {
            app.speaker.speakAnnouncement(editor.textValue.ifEmpty { context.getString(R.string.braille_nothing_typed) }, interrupt = true)
        }) { Text(stringResource(R.string.braille_speak)) }
        TextButton(onClick = {
            setStatus(exportBraille(app, editor.typedTranslation(), "brf"))
        }) { Text(stringResource(R.string.braille_export_brf)) }
        TextButton(onClick = {
            setStatus(exportBraille(app, editor.typedTranslation(), "pef"))
        }) { Text(stringResource(R.string.braille_export_pef)) }
    }
}

private fun exportBraille(app: TobiApplication, translation: BrailleTranslation, format: String): String {
    return try {
        val dir = File(app.cacheDir, "exports").apply { mkdirs() }
        val content = if (format == "brf") BrailleFileFormats.toBrf(translation)
            else BrailleFileFormats.toPef("Tobi Braille", translation, "tobi-${System.currentTimeMillis()}")
        val file = File.createTempFile("tobi-braille-", ".$format", dir)
        file.writeText(content, charset = Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        app.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = if (format == "brf") "application/octet-stream" else "application/x-pef+xml"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                app.getString(R.string.braille_export_done)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        app.getString(R.string.braille_export_done)
    } catch (e: IllegalArgumentException) {
        val message = e.message ?: app.getString(R.string.braille_export_failed)
        app.speaker.speakAnnouncement(message, interrupt = true)
        message
    } catch (e: Exception) {
        app.getString(R.string.braille_export_failed)
    }
}

@Composable
private fun ConvertTab(app: TobiApplication) {
    var input by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<BrailleConversion?>(null) }
    var status by remember { mutableStateOf("") }
    var toPrint by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(BrailleMode.UEB_GRADE1) }
    var nativeEngine by remember { mutableStateOf<LiblouisEngine?>(null) }
    var nativeTable by remember { mutableStateOf<String?>(null) }
    var engineChecked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    LaunchedEffect(app) {
        nativeEngine = withContext(Dispatchers.IO) { LiblouisAssets.prepare(app) }
        engineChecked = true
    }
    fun invalidate() { revision++; result = null; status = "" }
    Text(stringResource(R.string.braille_converter_intro), modifier = Modifier.semantics { heading() })
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !toPrint, onClick = { toPrint = false; invalidate() }, label = { Text(stringResource(R.string.braille_to_cells)) })
        FilterChip(selected = toPrint, onClick = { toPrint = true; invalidate() }, label = { Text(stringResource(R.string.braille_to_print)) })
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = nativeTable == null && mode == BrailleMode.UEB_GRADE1, onClick = { nativeTable = null; mode = BrailleMode.UEB_GRADE1; invalidate() }, label = { Text(stringResource(R.string.braille_mode_ueb)) })
        FilterChip(selected = nativeTable == null && mode == BrailleMode.COMPUTER_8_DOT, onClick = { nativeTable = null; mode = BrailleMode.COMPUTER_8_DOT; invalidate() }, label = { Text(stringResource(R.string.braille_mode_computer)) })
    }
    nativeEngine?.let { engine ->
        Text(stringResource(R.string.braille_liblouis_ready, engine.version), modifier = Modifier.semantics { heading() })
        engine.tables.forEach { (table, label) ->
            FilterChip(selected = nativeTable == table, onClick = { nativeTable = table; invalidate() }, label = { Text(label) })
        }
    } ?: Text(stringResource(if (engineChecked) R.string.braille_liblouis_unavailable else R.string.braille_liblouis_loading))
    OutlinedTextField(value = input, onValueChange = { input = it; invalidate() },
        label = { Text(stringResource(R.string.braille_converter_input)) }, modifier = Modifier.fillMaxWidth(), minLines = 4, maxLines = 8)
    OutlinedButton(onClick = {
        invalidate()
        val currentRevision = revision
        val capturedInput = input
        val capturedMode = mode
        val capturedDirection = toPrint
        val capturedTable = nativeTable
        val capturedEngine = nativeEngine
        busy = true
        scope.launch {
            try {
                val converted = withContext(Dispatchers.Default) {
                    if (capturedTable != null) {
                        checkNotNull(capturedEngine) { "Liblouis is unavailable." }
                            .convert(capturedInput, capturedTable, capturedDirection)
                    } else BrailleConverter.convert(capturedInput, capturedMode, capturedDirection)
                }
                if (currentRevision == revision) { result = converted; status = converted.status }
            } catch (e: IllegalArgumentException) {
                if (currentRevision == revision) status = e.message ?: context.getString(R.string.braille_export_failed)
            } catch (e: IllegalStateException) {
                if (currentRevision == revision) status = e.message ?: context.getString(R.string.braille_export_failed)
            } finally {
                busy = false
                if (currentRevision == revision && status.isNotEmpty()) app.speaker.speakAnnouncement(status, interrupt = true)
            }
        }
    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.braille_convert_now)) }
    if (status.isNotEmpty()) Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    result?.let { converted ->
        OutlinedTextField(value = converted.output, onValueChange = {}, readOnly = true, minLines = 3, maxLines = 8,
            label = { Text(stringResource(R.string.braille_converter_result)) }, modifier = Modifier.fillMaxWidth())
        TextButton(enabled = toPrint || converted.canExportBraille, onClick = {
            clipboard.setText(AnnotatedString(converted.output)); status = context.getString(R.string.braille_result_copied)
            app.speaker.speakAnnouncement(status, interrupt = true)
        }) { Text(stringResource(R.string.braille_copy_result)) }
        if (toPrint) TextButton(onClick = { app.speaker.speakAnnouncement(converted.output, interrupt = true) }) { Text(stringResource(R.string.braille_speak)) }
        if (converted.canExportBraille) {
            val translation = converted.translation!!
            TextButton(enabled = translation.cells.all { it < 64 }, onClick = { status = exportBraille(app, translation, "brf") }) { Text(stringResource(R.string.braille_export_brf)) }
            TextButton(onClick = { status = exportBraille(app, translation, "pef") }) { Text(stringResource(R.string.braille_export_pef)) }
        }
    }
}

@Composable
private fun LearnTab(app: TobiApplication) {
    var lessonIndex by remember { mutableIntStateOf(0) }
    var tutor by remember { mutableStateOf<BrailleTutor?>(null) }
    var chord by remember { mutableIntStateOf(0) }
    var feedback by remember { mutableStateOf("") }
    var announcedPrompt by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.braille_lesson), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            BrailleCourse.lessons.forEachIndexed { i, lesson ->
                FilterChip(selected = i == lessonIndex, onClick = {
                    lessonIndex = i; tutor = BrailleTutor(lesson); chord = 0; feedback = ""; announcedPrompt = ""
                }, label = { Text(lesson.title) })
            }
        }
        val current = tutor?.current
        if (tutor == null || tutor!!.finished) {
            Text(stringResource(R.string.braille_lesson_start), style = MaterialTheme.typography.bodyLarge)
            if (tutor != null && tutor!!.finished) {
                Text(stringResource(R.string.braille_lesson_done, tutor!!.correct, tutor!!.attempted), style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(onClick = { tutor = BrailleTutor(BrailleCourse.lessons[lessonIndex]); feedback = "" }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.braille_lesson_begin), style = MaterialTheme.typography.titleMedium)
            }
        } else if (current != null) {
            val prompt = current.prompt
            LaunchedEffect(prompt) {
                if (announcedPrompt != prompt) {
                    announcedPrompt = prompt
                    app.speaker.speakAnnouncement(prompt, interrupt = true)
                }
            }
            Text(prompt, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (feedback.isNotEmpty()) {
                Text(feedback, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            DotKeyboard(dotsDown = (1..8).filter { chord and (1 shl (it - 1)) != 0 }.toSet(), onToggle = { dot -> chord = chord xor (1 shl (dot - 1)) }, enabled = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = {
                    val result = tutor!!.submit(chord)
                    chord = 0
                    feedback = result.message
                    app.speaker.speakAnnouncement(result.message, interrupt = true)
                }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.braille_submit), style = MaterialTheme.typography.titleMedium) }
                TextButton(onClick = { tutor!!.skip(); feedback = "" }) { Text(stringResource(R.string.braille_skip)) }
            }
            Text(stringResource(R.string.braille_score, tutor!!.correct, tutor!!.attempted), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
