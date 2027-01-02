package com.lightworldtech.tobiassistant

import android.app.Application
import com.lightworldtech.tobiassistant.data.db.DocumentsDatabase
import com.lightworldtech.tobiassistant.data.repository.DocumentRepository
import com.lightworldtech.tobiassistant.data.repository.ExportService
import com.lightworldtech.tobiassistant.data.repository.SettingsRepository
import com.lightworldtech.tobiassistant.ocr.MlKitOcrEngine
import com.lightworldtech.tobiassistant.speech.TobiSpeaker

/**
 * Manual dependency container: small, predictable, and debuggable with
 * TalkBack-friendly UI tests. A service locator keeps the pilot free of DI
 * codegen while modules stay decoupled behind interfaces (core/contracts).
 */
class TobiApplication : Application() {

    lateinit var database: DocumentsDatabase
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var documents: DocumentRepository
        private set
    lateinit var exports: ExportService
        private set
    lateinit var speaker: TobiSpeaker
        private set
    lateinit var ocrEngine: MlKitOcrEngine
        private set

    /** App-lifetime coroutine scope for fire-and-forget work (share intake). */
    val applicationScope: kotlinx.coroutines.CoroutineScope =
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

    /** Incoming share / Open-With import coordinator (TA-001A P1-8). */
    val shareIntake by lazy { ShareIntake(this) }

    /**
     * One-shot import summary note carried from an import (Home, camera or
     * share intake) into the reader, where it is announced (TA-001A P0-5/P0-6).
     */
    @Volatile var pendingImportNote: String? = null

    override fun onCreate() {
        super.onCreate()
        // PDFBox (Android port) needs a one-time resource loader init before
        // any PDF parsing or font loading happens.
        com.tom_roush.pdfbox.util.PDFBoxResourceLoader.init(applicationContext)
        database = DocumentsDatabase.get(this)
        settings = SettingsRepository(this)
        ocrEngine = MlKitOcrEngine(this)
        documents = DocumentRepository(this, database, ocrEngine)
        exports = ExportService(this, documents)
        speaker = TobiSpeaker(this).also { it.startup() }
    }

    /** Localized per-page issue summary, spoken when the reader opens (P0-5/P0-6 + §1). */
    fun importSummaryNote(summary: com.lightworldtech.tobiassistant.domain.ImportSummary): String {
        val parts = mutableListOf<String>()
        if (summary.unreadablePages > 0) {
            parts.add(getString(com.lightworldtech.tobiassistant.R.string.summary_unreadable, summary.unreadablePages))
        }
        if (summary.emptyPages > 0) {
            parts.add(getString(com.lightworldtech.tobiassistant.R.string.summary_empty_pages, summary.emptyPages))
        }
        if (summary.lowConfidencePages > 0) {
            parts.add(getString(com.lightworldtech.tobiassistant.R.string.summary_low_confidence, summary.lowConfidencePages))
        }
        if (summary.hybridPages > 0) {
            parts.add(getString(com.lightworldtech.tobiassistant.R.string.summary_hybrid_pages, summary.hybridPages))
        }
        if (summary.repairedPages > 0) {
            parts.add(getString(com.lightworldtech.tobiassistant.R.string.summary_repaired_pages, summary.repairedPages))
        }
        parts.addAll(summary.notes)
        return parts.joinToString(" ")
    }
}
