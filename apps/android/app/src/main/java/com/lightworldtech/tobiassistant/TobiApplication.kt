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
}
