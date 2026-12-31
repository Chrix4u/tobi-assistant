package com.lightworldtech.tobiassistant.ui.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.repository.DocumentRepository
import com.lightworldtech.tobiassistant.data.repository.ImportException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ImportState {
    data object Idle : ImportState
    data class Working(val status: String) : ImportState
    data class Done(val documentId: Long, val title: String) : ImportState
    data class Failed(val reason: String) : ImportState
}

/**
 * Handles the "Open Document" import pipeline: pick files with SAF, import
 * them with progress, then hand the new document id to the reader.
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
        val images = uris.filterNot { it in pdfs }

        viewModelScope.launch {
            var lastDocId = -1L
            try {
                for (pdf in pdfs) {
                    lastDocId = withContext(Dispatchers.IO) {
                        app.documents.importPdf(pdf, listener())
                    }
                }
                if (images.isNotEmpty()) {
                    lastDocId = withContext(Dispatchers.IO) {
                        app.documents.importImages(images, listener())
                    }
                }
                if (lastDocId >= 0) {
                    val title = app.database.documentDao().getById(lastDocId)?.title.orEmpty()
                    _importState.value = ImportState.Done(lastDocId, title)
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

    fun consumeResult() {
        _importState.value = ImportState.Idle
    }
}
