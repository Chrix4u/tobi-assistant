package com.lightworldtech.tobiassistant

import android.content.Context
import android.net.Uri
import com.lightworldtech.tobiassistant.data.repository.ImportException
import com.lightworldtech.tobiassistant.data.repository.ImportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Imports documents handed to Tobi from other apps (TA-001A P1-8):
 * WhatsApp/Gmail "Share", and Open With / VIEW from file managers.
 * The UI observes [state] and announces progress; finished imports carry
 * the document id plus the per-page issue summary into the reader.
 */
class ShareIntake(private val app: TobiApplication) {

    sealed interface State {
        data object Idle : State
        data class Working(val status: String) : State
        data class Done(val documentId: Long, val summaryNote: String) : State
        data class Failed(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private var running = false

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty() || running) return
        running = true
        val context = app as Context
        _state.value = State.Working(context.getString(R.string.import_creating_document))

        app.applicationScope.launch {
            try {
                val result: ImportResult = withContext(Dispatchers.IO) {
                    val pdfs = uris.filter {
                        it.lastPathSegment?.contains(".pdf", ignoreCase = true) == true ||
                            context.contentResolver.getType(it) == "application/pdf"
                    }
                    val texts = uris.filter { uri ->
                        com.lightworldtech.tobiassistant.domain.formats.RichTextExtractor.isSupported(
                            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        )
                    }
                    val images = uris.filterNot { it in pdfs || it in texts }
                    var last: ImportResult? = null
                    for (pdf in pdfs) {
                        last = app.documents.importPdf(pdf, listener())
                    }
                    for (text in texts) {
                        last = app.documents.importTextFile(text, listener())
                    }
                    if (images.isNotEmpty()) {
                        last = app.documents.importImages(images, listener())
                    }
                    last ?: throw ImportException(context.getString(R.string.import_unsupported_type))
                }
                app.pendingImportNote = app.importSummaryNote(result.summary).ifEmpty { null }
                _state.value = State.Done(result.documentId, app.pendingImportNote ?: "")
            } catch (e: ImportException) {
                _state.value = State.Failed(e.message ?: context.getString(R.string.error_generic))
            } catch (_: Exception) {
                _state.value = State.Failed(context.getString(R.string.error_generic))
            } finally {
                running = false
            }
        }
    }

    private fun listener() = object : com.lightworldtech.tobiassistant.data.repository.DocumentRepository.ProgressListener {
        override fun onStatus(message: String) {
            _state.value = State.Working(message)
        }
        override fun onPage(page: Int, total: Int) {
            _state.value = State.Working(
                (app as Context).getString(R.string.import_page_progress, page, total)
            )
        }
    }

    fun consume() {
        _state.value = State.Idle
    }
}
