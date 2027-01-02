package com.lightworldtech.tobiassistant.ui.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.repository.DocumentRepository
import com.lightworldtech.tobiassistant.data.repository.ImportException
import com.lightworldtech.tobiassistant.data.repository.ImportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ImportState {
    data object Idle : ImportState
    data class Working(val status: String) : ImportState
    data class Done(val documentId: Long, val title: String, val summaryNote: String) : ImportState
    data class Failed(val reason: String) : ImportState
}

/**
 * Handles the "Open Document" import pipeline: pick files with SAF (or
 * receive shared files from other apps), import them with spoken progress,
 * then hand the new document id to the reader.
 */
class HomeViewModel(private val app: TobiApplication) : ViewModel() {

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val context = app as Context
        val pdfs = uris.filter {
            it.lastPathSegment?.contains(".pdf", ignoreCase = true) == true ||
                context.contentResolver.getType(it) == "application/pdf"
        }
        val texts = uris.filter { uri ->
            com.lightworldtech.tobiassistant.domain.formats.RichTextExtractor.isSupported(
                (app as Context).contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            )
        }
        val images = uris.filterNot { it in pdfs || it in texts }

        viewModelScope.launch {
            var last: ImportResult? = null
            try {
                for (pdf in pdfs) {
                    last = withContext(Dispatchers.IO) {
                        app.documents.importPdf(pdf, listener())
                    }
                }
                for (text in texts) {
                    last = withContext(Dispatchers.IO) { app.documents.importTextFile(text, listener()) }
                }
                if (images.isNotEmpty()) {
                    last = withContext(Dispatchers.IO) {
                        app.documents.importImages(images, listener())
                    }
                }
                if (last != null) {
                    val result = last
                    val title = app.database.documentDao().getById(result.documentId)?.title.orEmpty()
                    _importState.value = ImportState.Done(result.documentId, title, app.importSummaryNote(result.summary))
                } else {
                    _importState.value = ImportState.Failed(
                        context.getString(com.lightworldtech.tobiassistant.R.string.import_unsupported_type)
                    )
                }
            } catch (e: ImportException) {
                _importState.value = ImportState.Failed(e.message ?: context.getString(com.lightworldtech.tobiassistant.R.string.error_generic))
            } catch (_: Exception) {
                _importState.value = ImportState.Failed(
                    context.getString(com.lightworldtech.tobiassistant.R.string.error_generic)
                )
            }
        }
    }

    private fun listener() = object : DocumentRepository.ProgressListener {
        override fun onStatus(message: String) {
            _importState.value = ImportState.Working(message)
        }
        override fun onPage(page: Int, total: Int) {
            _importState.value = ImportState.Working(
                (app as Context).getString(com.lightworldtech.tobiassistant.R.string.import_page_progress, page, total)
            )
        }
    }

    /**
     * P0-03: cooperative cancellation — the running import stops at the next
     * page boundary, the partial document is cleaned up and the user sees an
     * "import canceled" message instead of a half-readable document.
     */
    fun cancelImport() {
        app.documents.requestCancelImport()
    }

    fun consumeResult() {
        _importState.value = ImportState.Idle
    }
}
