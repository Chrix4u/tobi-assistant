package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.data.db.BookmarkEntity
import com.lightworldtech.tobiassistant.data.db.DocumentEntity
import com.lightworldtech.tobiassistant.data.db.DocumentsDatabase
import com.lightworldtech.tobiassistant.data.db.PageEntity
import com.lightworldtech.tobiassistant.data.db.deleteDocumentCascade
import com.lightworldtech.tobiassistant.domain.BlockKind
import com.lightworldtech.tobiassistant.domain.BookmarkRelocator
import com.lightworldtech.tobiassistant.domain.ImportPolicy
import com.lightworldtech.tobiassistant.domain.ImportSummary
import com.lightworldtech.tobiassistant.domain.NativeOcrMerger
import com.lightworldtech.tobiassistant.domain.OcrEngine
import com.lightworldtech.tobiassistant.domain.OcrPageResult
import com.lightworldtech.tobiassistant.domain.OrientationPolicy
import com.lightworldtech.tobiassistant.domain.PageKind
import com.lightworldtech.tobiassistant.domain.TextLayerReliability
import com.lightworldtech.tobiassistant.domain.TextLayoutEngine
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import com.lightworldtech.tobiassistant.domain.TobiPage
import com.lightworldtech.tobiassistant.ocr.BitmapTools
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Recoverable import failure with a user-presentable message. */
class ImportException(message: String) : Exception(message)

/** Import outcome: the new document id plus per-page statistics (TA-001A P0-5/P0-6). */
data class ImportResult(val documentId: Long, val summary: ImportSummary)

/** Deletion outcome: derived files that could not be removed are REPORTED (TA-001A P1-11). */
data class DeleteReport(val filesFailedToDelete: Int)

/** §5 search/filter criteria for My Documents. */
data class DocumentQuery(
    val searchText: String? = null,
    val sourceType: String? = null,
    val importStartMs: Long? = null,
    val importEndMs: Long? = null,
    val openedStartMs: Long? = null,
    val openedEndMs: Long? = null,
    val readStartMs: Long? = null,
    val readEndMs: Long? = null,
    val bookmarkedOnly: Boolean = false,
    /** null = all; "unread", "in_progress", "completed" otherwise. */
    val status: String? = null,
    val sort: Sort = Sort.RECENTLY_READ
) {
    enum class Sort { TITLE, NEWEST, OLDEST, RECENTLY_READ }

    fun hasActiveFilters(): Boolean =
        !searchText.isNullOrBlank() || sourceType != null ||
            importStartMs != null || importEndMs != null ||
            openedStartMs != null || openedEndMs != null ||
            readStartMs != null || readEndMs != null ||
            bookmarkedOnly || status != null || sort != Sort.RECENTLY_READ
}

/**
 * The import pipeline: turns images, PDFs and camera captures into stored,
 * readable Tobi documents. Everything runs on this device; nothing is uploaded.
 *
 * TA-001A §1 (second round): native PDF text goes through the shared
 * TextLayoutEngine (adaptive layout reconstruction — columns, tables,
 * headings, paragraphs); unreliable text layers (broken font maps) are
 * detected and re-read with OCR while the raw layer is preserved; the raw
 * and reading texts are stored separately. Originals are preserved so any
 * document can be REPROCESSED later without losing files, bookmarks or
 * reading history.
 *
 * Page classification (per page):
 *   native text  -> layout-engine reconstruction, no OCR;
 *   hybrid       -> native text preserved + embedded image text merged;
 *   unreliable   -> broken text layer re-read with OCR (raw layer kept);
 *   scanned      -> rendered and OCR'd like a photo;
 *   empty        -> stored as an empty page (numbering preserved, reported).
 */
class DocumentRepository(
    private val context: Context,
    private val db: DocumentsDatabase,
    private val ocr: OcrEngine
) {

    interface ProgressListener {
        fun onStatus(message: String)
        fun onPage(page: Int, total: Int)
    }

    /**
     * P0-03: cooperative cancellation. The UI calls [requestCancelImport]
     * while an import/reprocess is showing progress; the page loop throws at
     * the next page boundary, [cleanupFailedImport] removes the partial
     * document, and the user sees an "import canceled" message.
     */
    @Volatile private var importCancelled = false

    fun requestCancelImport() {
        importCancelled = true
    }

    private fun checkCancelled() {
        if (importCancelled) {
            throw ImportException(context.getString(R.string.import_cancelled))
        }
    }

    // ------------------------------------------------------------------ import

    suspend fun importImages(uris: List<Uri>, progress: ProgressListener): ImportResult {
        if (uris.isEmpty()) throw ImportException(context.getString(R.string.import_empty_file))
        val title = guessTitle(uris.first()) ?: timestampTitle("Image")
        return importBitmapSources(
            sources = uris.map { Source.UriSource(it, guessTitle(it)) },
            title = title,
            sourceType = "image",
            progress = progress
        )
    }

    suspend fun importCameraCaptures(jpegFiles: List<File>, progress: ProgressListener): ImportResult {
        if (jpegFiles.isEmpty()) throw ImportException(context.getString(R.string.import_empty_file))
        return importBitmapSources(
            sources = jpegFiles.map { Source.FileSource(it) },
            title = timestampTitle("Scan"),
            sourceType = "camera",
            progress = progress
        )
    }

    private sealed interface Source {
        data class UriSource(val uri: Uri, val displayName: String?) : Source
        data class FileSource(val file: File) : Source
    }

    private suspend fun importBitmapSources(
        sources: List<Source>,
        title: String,
        sourceType: String,
        progress: ProgressListener
    ): ImportResult {
        val docId = createDocumentShell(title, sourceType, sources.size)
        val dir = documentDir(docId)
        val summary = ImportSummary().apply { totalPages = sources.size }
        try {
            val entities = mutableListOf<PageEntity>()
            for ((index, source) in sources.withIndex()) {
                progress.onPage(index + 1, sources.size)
                // TA-001A §1/§6: preserve the ORIGINAL file untouched so it
                // can be reprocessed and never depends on the processed copy.
                preserveOriginal(dir, index, source)
                val bitmap = decodeForOcr(source)
                if (bitmap == null) {
                    // Unreadable input: keep the page (numbering), report it.
                    entities.add(pageEntity(docId, index, "", null, 0, 0, null, fromOcr = false, lowConfidence = false))
                    summary.unreadablePages++
                    continue
                }
                val enhanced = BitmapTools.enhanceContrast(bitmap)
                val (result, finalBitmap) = recognizeWithOrientationRetry(enhanced)
                val imagePath = "page-$index.jpg"
                val saved = BitmapTools.saveJpeg(finalBitmap, File(dir, imagePath))
                if (!saved) summary.unreadablePages++
                val storedText = result.fullText
                if (storedText.trim().isEmpty()) summary.emptyPages++
                if (result.lowConfidence) summary.lowConfidencePages++
                entities.add(
                    pageEntity(
                        docId, index, storedText,
                        if (saved) imagePath else null,
                        result.width, result.height,
                        ocrLayoutJson(result, docId), fromOcr = true, lowConfidence = result.lowConfidence
                    )
                )
                if (finalBitmap !== enhanced && finalBitmap !== bitmap) finalBitmap.recycle()
                if (enhanced !== bitmap) enhanced.recycle()
            }
            db.pageDao().insertPages(entities)
            syncFts(docId)
        } catch (e: Exception) {
            cleanupFailedImport(docId)
            throw e
        }
        return ImportResult(docId, summary)
    }

    /** Copies the raw source file next to the processed data (§6 originals). */
    private fun preserveOriginal(dir: File, index: Int, source: Source) {
        try {
            val target = File(dir, "original-$index")
            when (source) {
                is Source.UriSource -> {
                    if (!target.exists()) {
                        context.contentResolver.openInputStream(source.uri)?.use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        }
                    }
                }
                is Source.FileSource -> {
                    if (!target.exists()) source.file.copyTo(target, overwrite = true)
                }
            }
        } catch (_: Exception) {
            // Preservation is best-effort; the processed page remains usable.
        }
    }

    /**
     * First pass at the EXIF-corrected orientation; when almost nothing is
     * recognized the photo may be sideways — retry the remaining rotations
     * and keep the pass with the most recognized text (TA-001A P1-13).
     */
    private suspend fun recognizeWithOrientationRetry(base: Bitmap): Pair<OcrPageResult, Bitmap> {
        val first = ocr.recognize(base)
        val firstChars = first.fullText.trim().length
        if (!OrientationPolicy.needsRetry(firstChars)) return first to base

        var bestResult = first
        var bestBitmap: Bitmap = base
        var bestChars = firstChars
        for (rotation in OrientationPolicy.RETRY_ROTATIONS) {
            var rotated: Bitmap? = null
            try {
                rotated = BitmapTools.rotate(base, rotation)
                val candidate = ocr.recognize(rotated)
                val chars = candidate.fullText.trim().length
                if (chars > bestChars) {
                    if (bestBitmap !== base) bestBitmap.recycle()
                    bestResult = candidate
                    bestBitmap = rotated
                    bestChars = chars
                } else {
                    rotated.recycle()
                }
            } catch (_: Exception) {
                rotated?.recycle()
            }
        }
        return bestResult to bestBitmap
    }

    /**
     * TA-008: Word, Excel, PowerPoint, HTML, EPUB and plain-text files. Every extracted
     * block becomes a layout block so the reader announces headings and list items.
     */
    suspend fun importTextFile(uri: Uri, progress: ProgressListener): ImportResult {
        val name = guessTitle(uri) ?: "document.txt"
        if (!com.lightworldtech.tobiassistant.domain.formats.RichTextExtractor.isSupported(name)) {
            throw ImportException(context.getString(R.string.import_unsupported_type))
        }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw ImportException(context.getString(R.string.import_empty_file))
            val extracted = com.lightworldtech.tobiassistant.domain.formats.RichTextExtractor.extract(name, bytes)
            if (extracted.pages.isEmpty()) {
                throw ImportException(extracted.warnings.firstOrNull() ?: context.getString(R.string.import_empty_file))
            }
            val docId = createDocumentShell(extracted.title, "text", extracted.pages.size, name)
            val dir = documentDir(docId)
            try {
                dir.mkdirs()
                File(dir, "original" + name.substringAfterLast('.', ".txt").lowercase()).writeBytes(bytes)
                val summary = ImportSummary().apply { totalPages = extracted.pages.size }
                val entities = extracted.pages.mapIndexed { i, page ->
                    progress.onPage(i + 1, extracted.pages.size)
                    val raw = page.blocks.joinToString("\n\n") { it.text }
                    if (raw.isBlank()) summary.emptyPages++
                    val layout = com.lightworldtech.tobiassistant.domain.TextLayoutEngine.PageLayout(
                        raw, emptyList(), page.blocks.map { com.lightworldtech.tobiassistant.domain.LayoutBlock(it.kind, it.text, 0) }
                    )
                    PageEntity(
                        documentId = docId, pageIndex = i, text = raw,
                        layoutJson = PageLayoutJson.encode(layout, 595.0, 842.0), fromOcr = false
                    )
                }
                db.pageDao().insertPages(entities)
                syncFts(docId)
                summary.notes.addAll(extracted.warnings)
                ImportResult(docId, summary)
            } catch (e: Exception) {
                cleanupFailedImport(docId)
                throw e
            }
        }
    }

    suspend fun importPdf(uri: Uri, progress: ProgressListener): ImportResult {
        // Copy to a private file first: PdfRenderer and PDFBox both need a
        // seekable local file, and SAF streams are not reliably seekable.
        val cached = File(context.cacheDir, "import-${System.currentTimeMillis()}.pdf")
        val size = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(cached).use { output -> input.copyTo(output) }
            } ?: throw ImportException(context.getString(R.string.import_unsupported_type))
            cached.length()
        } catch (e: ImportException) {
            cached.delete(); throw e
        } catch (e: Exception) {
            cached.delete(); throw ImportException(context.getString(R.string.import_corrupt_file))
        }
        if (size == 0L) {
            cached.delete()
            throw ImportException(context.getString(R.string.import_empty_file))
        }

        val title = guessTitle(uri)?.removeSuffix(".pdf") ?: timestampTitle("Document")
        return try {
            val result = importPdfFile(cached, title, guessTitle(uri), progress)
            cached.delete()
            result
        } catch (e: Exception) {
            cached.delete()
            throw e
        }
    }

    private suspend fun importPdfFile(
        pdf: File,
        title: String,
        originalFileName: String?,
        progress: ProgressListener
    ): ImportResult {
        // Password-protected PDFs fail with an EXPLICIT accessible error (TA-001A P1-12).
        val doc = try {
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(pdf)
        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            throw ImportException(context.getString(R.string.import_pdf_password))
        } catch (e: Exception) {
            throw ImportException(context.getString(R.string.import_corrupt_file))
        }
        doc.use { document ->
            if (document.isEncrypted) {
                throw ImportException(context.getString(R.string.import_pdf_password))
            }
            val pageCount = document.numberOfPages
            if (pageCount <= 0) throw ImportException(context.getString(R.string.import_empty_file))
            val docId = createDocumentShell(title, "pdf", pageCount, originalFileName)
            val dir = documentDir(docId)
            // P0-03: copy the UNTOUCHED original into persistent storage
            // BEFORE processing, so reprocessing, Original view and exports
            // never depend on the SAF source — and a mid-import failure can
            // never leave a readable document whose original is missing.
            try {
                pdf.copyTo(File(dir, "original.pdf"), overwrite = true)
            } catch (e: Exception) {
                cleanupFailedImport(docId)
                throw ImportException(context.getString(R.string.import_storage_error))
            }
            val summary = processPdfPages(document, pdf, pageCount, docId, dir, progress)
            return ImportResult(docId, summary)
        }
    }

    /** Shared by first import and reprocess: classifies and stores every page.
     * P0-03: [forceOcr] (user-selectable from the reader) re-reads every PDF
     * page with OCR regardless of the embedded layer, while still preserving
     * the raw embedded text for transparency. */
    private suspend fun processPdfPages(
        document: com.tom_roush.pdfbox.pdmodel.PDDocument,
        pdf: File,
        pageCount: Int,
        docId: Long,
        dir: File,
        progress: ProgressListener,
        forceOcr: Boolean = false
    ): ImportSummary {
        val summary = ImportSummary().apply { totalPages = pageCount }
        val stripper = LayoutPdfTextStripper()
        val renderer = openRenderer(pdf)
        val entities = mutableListOf<PageEntity>()
        importCancelled = false
        try {
            for (i in 0 until pageCount) {
                progress.onPage(i + 1, pageCount)
                checkCancelled() // P0-03: cooperative cancel between pages

                // TA-001A §1: layout-aware extraction replaces the plain stripper.
                val layout = try {
                    extractPdfPageLayout(document, i, stripper)
                } catch (_: Exception) {
                    TextLayoutEngine.PageLayout("", emptyList(), emptyList())
                }
                val nativeReading = layout.readingText
                val nativeRaw = layout.rawText
                val reliability = TextLayerReliability.evaluate(nativeRaw)
                val hasContentImage = pageHasContentImages(document, i)

                when (if (forceOcr) PageKind.SCANNED_IMAGE
                else ImportPolicy.classify(nativeReading.trim().length, hasContentImage, reliability.reliable)) {
                    PageKind.NATIVE_TEXT -> {
                        entities.add(
                            pageEntity(
                                docId, i, nativeReading,
                                imagePath = null, imageWidth = 0, imageHeight = 0,
                                layout = PageLayoutJson.encode(
                                    layout,
                                    pageSize(document, i).first,
                                    pageSize(document, i).second
                                ),
                                fromOcr = false, lowConfidence = false,
                                rawText = nativeRaw
                            )
                        )
                    }

                    PageKind.HYBRID -> {
                        summary.hybridPages++
                        val rendered = renderPdfPage(renderer, i)
                        if (rendered == null) {
                            entities.add(pageEntity(docId, i, nativeReading, null, 0, 0, null, fromOcr = false, lowConfidence = false, rawText = nativeRaw))
                            summary.unreadablePages++
                            continue
                        }
                        val enhanced = BitmapTools.enhanceContrast(rendered)
                        val result = try {
                            ocr.recognize(enhanced)
                        } catch (e: Exception) {
                            entities.add(pageEntity(docId, i, nativeReading, null, 0, 0, null, fromOcr = false, lowConfidence = false, rawText = nativeRaw))
                            summary.unreadablePages++
                            if (enhanced !== rendered) enhanced.recycle()
                            continue
                        }
                        // P0-03: keep the image-only OCR lines WITH their
                        // boxes, merge their text, and encode BOTH the native
                        // blocks and image-only blocks into the layout — the
                        // reader previously preferred the native-only blocks,
                        // so merged OCR content was stored but invisible in
                        // Reading view.
                        val imageLines = NativeOcrMerger.extractImageLines(nativeReading, result.allLines)
                        val merged = NativeOcrMerger.merge(nativeReading, imageLines.map { it.text })
                        val (pw, ph) = pageSize(document, i)
                        entities.add(
                            pageEntity(
                                docId, i, merged, null, 0, 0,
                                PageLayoutJson.encodeHybrid(layout, imageLines, result.width, result.height, pw, ph),
                                fromOcr = false, lowConfidence = result.lowConfidence,
                                rawText = nativeRaw
                            )
                        )
                        if (result.lowConfidence) summary.lowConfidencePages++
                        if (enhanced !== rendered) enhanced.recycle()
                    }

                    PageKind.UNRELIABLE_TEXT -> {
                        // §1: the text layer is garbage — re-read the page
                        // with OCR, but PRESERVE the raw layer for transparency.
                        summary.repairedPages++
                        val rendered = renderPdfPage(renderer, i)
                        if (rendered == null) {
                            entities.add(pageEntity(docId, i, "", null, 0, 0, null, fromOcr = false, lowConfidence = false, rawText = nativeRaw))
                            summary.unreadablePages++
                            continue
                        }
                        val enhanced = BitmapTools.enhanceContrast(rendered)
                        val result = try {
                            ocr.recognize(enhanced)
                        } catch (e: Exception) {
                            entities.add(pageEntity(docId, i, "", null, 0, 0, null, fromOcr = false, lowConfidence = false, rawText = nativeRaw))
                            summary.unreadablePages++
                            if (enhanced !== rendered) enhanced.recycle()
                            continue
                        }
                        val (pw, ph) = pageSize(document, i)
                        entities.add(
                            pageEntity(
                                docId, i, result.fullText, null, 0, 0,
                                PageLayoutJson.encodeOcrLines(result.allLines, result.width, result.height, pw, ph),
                                fromOcr = true, lowConfidence = result.lowConfidence,
                                rawText = nativeRaw
                            )
                        )
                        if (result.fullText.trim().isEmpty()) summary.emptyPages++
                        if (result.lowConfidence) summary.lowConfidencePages++
                        if (enhanced !== rendered) enhanced.recycle()
                    }

                    PageKind.SCANNED_IMAGE -> {
                        val rendered = renderPdfPage(renderer, i)
                        if (rendered == null) {
                            entities.add(pageEntity(docId, i, "", null, 0, 0, null, fromOcr = false, lowConfidence = false))
                            summary.unreadablePages++
                            continue
                        }
                        val enhanced = BitmapTools.enhanceContrast(rendered)
                        val result = try {
                            ocr.recognize(enhanced)
                        } catch (e: Exception) {
                            entities.add(pageEntity(docId, i, "", null, 0, 0, null, fromOcr = false, lowConfidence = false))
                            summary.unreadablePages++
                            if (enhanced !== rendered) enhanced.recycle()
                            continue
                        }
                        val imagePath = "page-$i.jpg"
                        val saved = BitmapTools.saveJpeg(enhanced, File(dir, imagePath))
                        if (!saved) summary.unreadablePages++
                        if (result.fullText.trim().isEmpty()) summary.emptyPages++
                        if (result.lowConfidence) summary.lowConfidencePages++
                        val (pw, ph) = pageSize(document, i)
                        entities.add(
                            pageEntity(
                                docId, i, result.fullText,
                                if (saved) imagePath else null,
                                result.width, result.height,
                                PageLayoutJson.encodeOcrLines(result.allLines, result.width, result.height, pw, ph),
                                fromOcr = true, lowConfidence = result.lowConfidence,
                                // P0-03: keep the embedded layer (if any) for
                                // transparency when OCR was forced or routed
                                rawText = nativeRaw.ifEmpty { null }
                            )
                        )
                        if (enhanced !== rendered) enhanced.recycle()
                    }

                    PageKind.EMPTY -> {
                        // Blank page: stored so numbering is preserved (P0-5).
                        entities.add(pageEntity(docId, i, "", null, 0, 0, null, fromOcr = false, lowConfidence = false))
                        summary.emptyPages++
                    }
                }
            }
        } catch (e: Exception) {
            cleanupFailedImport(docId)
            throw e
        } finally {
            renderer?.close()
        }
        db.pageDao().insertPages(entities)
        syncFts(docId)
        return summary
    }

    private fun pageSize(
        document: com.tom_roush.pdfbox.pdmodel.PDDocument,
        pageIndex: Int
    ): Pair<Double, Double> {
        return try {
            val page = document.getPage(pageIndex)
            val box = page.mediaBox
            if (page.rotation == 90 || page.rotation == 270) box.height.toDouble() to box.width.toDouble()
            else box.width.toDouble() to box.height.toDouble()
        } catch (_: Exception) {
            595.0 to 842.0
        }
    }

    /** True when the page embeds a content image (not just logos/bullets). */
    private fun pageHasContentImages(
        document: com.tom_roush.pdfbox.pdmodel.PDDocument,
        pageIndex: Int
    ): Boolean {
        return try {
            val page = document.getPage(pageIndex) ?: return false
            val resources = page.resources ?: return false
            for (name in resources.xObjectNames) {
                val xObject = resources.getXObject(name) ?: continue
                if (xObject is com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject &&
                    ImportPolicy.isContentImage(xObject.width, xObject.height)
                ) return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------ reprocess

    /**
     * TA-001A §1: re-runs extraction on an EXISTING document with the current
     * engine. The document id, original files, reading history and completed
     * flag are preserved; bookmarks are relocated by their anchor text and
     * the ones that could only be page-relocated are reported.
     */
    suspend fun reprocessDocument(
        documentId: Long,
        progress: ProgressListener,
        forceOcr: Boolean = false
    ): ImportSummary {
        val entity = db.documentDao().getById(documentId)
            ?: throw ImportException(context.getString(R.string.error_generic))
        val original = originalFile(documentId)
            ?: throw ImportException(context.getString(R.string.reprocess_no_original))

        // Capture bookmarks (with anchors) BEFORE the text changes.
        val bookmarks = db.bookmarkDao().forDocument(documentId)
        for (bookmark in bookmarks.filter { it.anchorText.isNullOrBlank() }) {
            // v2 bookmarks predate anchors; their label IS the sentence text.
            db.bookmarkDao().insert(bookmark.copy(id = 0, anchorText = bookmark.label))
            db.bookmarkDao().delete(bookmark.id)
        }
        val currentBookmarks = db.bookmarkDao().forDocument(documentId)

        // Drop derived page data (FTS first — rowids point at pages).
        db.openHelper.writableDatabase.execSQL(
            "DELETE FROM pages_fts WHERE rowid IN (SELECT rowid FROM pages WHERE documentId = ?)",
            arrayOf(documentId)
        )
        db.pageDao().deleteForDocument(documentId)

        val dir = documentDir(documentId)
        // Clean derived page images so a fresh pipeline rebuilds them.
        dir.listFiles()?.filter { it.name.startsWith("page-") }?.forEach { it.delete() }

        val summary = when (entity.sourceType) {
            "pdf" -> {
                val doc = try {
                    com.tom_roush.pdfbox.pdmodel.PDDocument.load(original)
                } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
                    throw ImportException(context.getString(R.string.import_pdf_password))
                } catch (e: Exception) {
                    throw ImportException(context.getString(R.string.import_corrupt_file))
                }
                doc.use { document ->
                    if (document.isEncrypted) throw ImportException(context.getString(R.string.import_pdf_password))
                    processPdfPages(document, original, document.numberOfPages, documentId, dir, progress, forceOcr)
                }
            }
            else -> reprocessImages(documentId, dir, progress)
        }

        // Relocate bookmarks against the NEW sentence index (§1).
        val reloaded = loadDocument(documentId)
        val index = reloaded?.let { TextSegmenter.buildSentenceIndex(it) }
        var downgraded = 0
        if (index != null && index.size > 0) {
            for (bookmark in currentBookmarks) {
                val result = BookmarkRelocator.relocate(bookmark.anchorText ?: bookmark.label, bookmark.pageIndex, index)
                if (!result.relocated) downgraded++
                db.bookmarkDao().delete(bookmark.id)
                db.bookmarkDao().insert(
                    bookmark.copy(
                        id = 0,
                        globalSentenceIndex = result.globalSentenceIndex,
                        anchorText = bookmark.anchorText ?: bookmark.label
                    )
                )
            }
        }
        return summary
    }

    /** Image/camera documents: re-OCR the stored original or page image. */
    private suspend fun reprocessImages(documentId: Long, dir: File, progress: ProgressListener): ImportSummary {
        val pageCount = db.documentDao().getById(documentId)?.pageCount ?: 0
        val summary = ImportSummary().apply { totalPages = pageCount }
        val entities = mutableListOf<PageEntity>()
        importCancelled = false
        for (i in 0 until pageCount) {
            progress.onPage(i + 1, pageCount)
            checkCancelled() // P0-03: cooperative cancel between pages
            val source = File(dir, "original-$i").takeIf { it.exists() }
                ?: File(dir, "page-$i.jpg").takeIf { it.exists() }
            val bitmap = source?.let { BitmapTools.decodeScaled(it, BitmapTools.scanForExifRotation(it)) }
            if (bitmap == null) {
                entities.add(pageEntity(documentId, i, "", null, 0, 0, null, fromOcr = false, lowConfidence = false))
                summary.unreadablePages++
                continue
            }
            val enhanced = BitmapTools.enhanceContrast(bitmap)
            val (result, finalBitmap) = recognizeWithOrientationRetry(enhanced)
            val imagePath = "page-$i.jpg"
            val saved = BitmapTools.saveJpeg(finalBitmap, File(dir, imagePath))
            if (!saved) summary.unreadablePages++
            if (result.fullText.trim().isEmpty()) summary.emptyPages++
            if (result.lowConfidence) summary.lowConfidencePages++
            entities.add(
                pageEntity(
                    documentId, i, result.fullText,
                    if (saved) imagePath else null,
                    result.width, result.height,
                    ocrLayoutJson(result, documentId), fromOcr = true, lowConfidence = result.lowConfidence
                )
            )
            if (finalBitmap !== enhanced && finalBitmap !== bitmap) finalBitmap.recycle()
            if (enhanced !== bitmap) enhanced.recycle()
        }
        db.pageDao().insertPages(entities)
        syncFts(documentId)
        return summary
    }

    // ------------------------------------------------------------------ access

    suspend fun loadDocument(documentId: Long): TobiDocument? {
        val entity = db.documentDao().getById(documentId) ?: return null
        val pages = db.pageDao().forDocument(documentId)
        val tobiPages = pages.map { page ->
            val parsed = PageLayoutJson.parse(page.layoutJson)
            // §1: when the layout engine produced blocks, they define the
            // paragraphs (headings and list items kept as their own blocks).
            val paragraphs = when {
                parsed != null && parsed.blocks.isNotEmpty() ->
                    parsed.blocks.filter { it.kind != BlockKind.PAGE_NUMBER }.map { it.text }
                page.fromOcr ->
                    // OCR blocks already approximate visual paragraphs.
                    page.text.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
                else -> TextSegmenter.splitParagraphs(page.text)
            }
            TobiPage(
                pageIndex = page.pageIndex,
                text = page.text,
                paragraphs = paragraphs,
                imageFile = page.imagePath?.let { File(documentDir(documentId), it).absolutePath },
                imageWidth = page.imageWidth,
                imageHeight = page.imageHeight,
                layoutJson = page.layoutJson,
                fromOcr = page.fromOcr,
                lowConfidence = page.lowConfidence,
                rawText = page.rawText,
                blocks = parsed?.blocks ?: emptyList(),
                lines = parsed?.lines ?: emptyList()
            )
        }
        return TobiDocument(entity.id, entity.title, tobiPages)
    }

    suspend fun pageEntities(documentId: Long): List<PageEntity> =
        db.pageDao().forDocument(documentId)

    fun documentDir(documentId: Long): File =
        File(File(context.filesDir, "documents"), documentId.toString()).apply { mkdirs() }

    /** Per-document export cache (TA-001A P1-11: cleaned on delete). */
    fun exportDir(documentId: Long): File =
        File(File(context.cacheDir, "exports"), documentId.toString()).apply { mkdirs() }

    fun exportsRoot(): File = File(context.cacheDir, "exports")

    fun originalFile(documentId: Long): File? =
        documentDir(documentId).listFiles()?.firstOrNull { it.name == "original.pdf" || it.name.startsWith("original-") }

    suspend fun saveReadingPosition(documentId: Long, sentenceIndex: Int) {
        db.documentDao().updateProgress(documentId, System.currentTimeMillis(), sentenceIndex)
        recordReadingEvent(documentId)
    }

    suspend fun markOpened(documentId: Long) {
        val entity = db.documentDao().getById(documentId) ?: return
        db.documentDao().updateDocument(entity.copy(lastOpenedMs = System.currentTimeMillis()))
        recordReadingEvent(documentId)
    }

    /** §5: mark the document as completed (reached the end). */
    suspend fun markCompleted(documentId: Long) {
        db.documentDao().markCompleted(documentId)
    }

    /** §5: one reading event per day — a document stays discoverable from
     * every historical date it was read on. */
    private suspend fun recordReadingEvent(documentId: Long) {
        try {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = System.currentTimeMillis()
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val dayStart = calendar.timeInMillis
            val db0 = db.openHelper.writableDatabase
            db0.execSQL(
                "INSERT INTO reading_events (documentId, readMs) " +
                    "SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM reading_events WHERE documentId = ? AND readMs = ?)",
                arrayOf(documentId, dayStart, documentId, dayStart)
            )
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ search

    /**
     * §5: search + filter + sort over the library. Full-text search uses the
     * FTS4 index (title/filename match OR page-content match). All filters
     * are SQL with indexes; the list UI debounces before calling this.
     */
    suspend fun queryDocuments(query: DocumentQuery): List<DocumentEntity> {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()

        val term = query.searchText?.trim().orEmpty()
        if (term.isNotEmpty()) {
            val ftsTerm = term.split(Regex("\\s+"))
                .map { it.replace("\"", "") }
                .filter { it.isNotEmpty() }
                .joinToString(" ") { "\"$it\"" }
            where.add(
                "(d.title LIKE ? OR IFNULL(d.originalFileName, '') LIKE ? OR d.id IN " +
                    "(SELECT documentId FROM pages WHERE rowid IN " +
                    "(SELECT rowid FROM pages_fts WHERE pages_fts MATCH ?)))"
            )
            args.add("%$term%"); args.add("%$term%"); args.add(ftsTerm)
        }
        query.sourceType?.let { where.add("d.sourceType = ?"); args.add(it) }
        query.importStartMs?.let { where.add("d.createdMs >= ?"); args.add(it) }
        query.importEndMs?.let { where.add("d.createdMs <= ?"); args.add(it) }
        query.openedStartMs?.let { where.add("d.lastOpenedMs >= ?"); args.add(it) }
        query.openedEndMs?.let { where.add("d.lastOpenedMs <= ?"); args.add(it) }
        query.readStartMs?.let {
            where.add("EXISTS (SELECT 1 FROM reading_events e WHERE e.documentId = d.id AND e.readMs >= ?)")
            args.add(it)
        }
        query.readEndMs?.let {
            where.add("EXISTS (SELECT 1 FROM reading_events e WHERE e.documentId = d.id AND e.readMs <= ?)")
            args.add(it)
        }
        if (query.bookmarkedOnly) {
            where.add("EXISTS (SELECT 1 FROM bookmarks b WHERE b.documentId = d.id)")
        }
        when (query.status) {
            "unread" -> where.add("d.readingPosition = -1")
            "in_progress" -> where.add("d.readingPosition >= 0 AND d.completed = 0")
            "completed" -> where.add("d.completed = 1")
        }

        val order = when (query.sort) {
            DocumentQuery.Sort.TITLE -> "d.title COLLATE NOCASE ASC"
            DocumentQuery.Sort.NEWEST -> "d.createdMs DESC"
            DocumentQuery.Sort.OLDEST -> "d.createdMs ASC"
            DocumentQuery.Sort.RECENTLY_READ -> "d.lastOpenedMs DESC"
        }
        val sql = "SELECT d.* FROM documents d" +
            (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) +
            " ORDER BY $order"

        val result = mutableListOf<DocumentEntity>()
        try {
            val cursor: Cursor = db.openHelper.writableDatabase.query(sql, args.toTypedArray())
            result.addAll(cursorToDocuments(cursor))
        } catch (_: Exception) {
            // FTS may be unavailable on very old rows: fall back to title search.
            val fallback = db.openHelper.writableDatabase.query(
                "SELECT * FROM documents WHERE title LIKE ? OR IFNULL(originalFileName, '') LIKE ? " +
                    "ORDER BY lastOpenedMs DESC",
                arrayOf("%$term%", "%$term%")
            )
            result.addAll(cursorToDocuments(fallback))
        }
        return result
    }

    private fun cursorToDocuments(cursor: Cursor): List<DocumentEntity> {
        val result = mutableListOf<DocumentEntity>()
        cursor.use {
            while (it.moveToNext()) {
                result.add(
                    DocumentEntity(
                        id = it.getLong(it.getColumnIndexOrThrow("id")),
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        sourceType = it.getString(it.getColumnIndexOrThrow("sourceType")),
                        createdMs = it.getLong(it.getColumnIndexOrThrow("createdMs")),
                        lastOpenedMs = it.getLong(it.getColumnIndexOrThrow("lastOpenedMs")),
                        pageCount = it.getInt(it.getColumnIndexOrThrow("pageCount")),
                        readingPosition = it.getInt(it.getColumnIndexOrThrow("readingPosition")),
                        originalFileName = it.getString(it.getColumnIndexOrThrow("originalFileName")),
                        completed = it.getInt(it.getColumnIndexOrThrow("completed")) == 1
                    )
                )
            }
        }
        return result
    }

    // ------------------------------------------------------------------ bookmarks

    suspend fun addBookmark(
        documentId: Long,
        pageIndex: Int,
        paragraphIndex: Int,
        sentenceIndex: Int,
        globalSentenceIndex: Int,
        label: String,
        anchorText: String? = null
    ): Long {
        return db.bookmarkDao().insert(
            BookmarkEntity(
                documentId = documentId,
                pageIndex = pageIndex,
                paragraphIndex = paragraphIndex,
                sentenceIndex = sentenceIndex,
                globalSentenceIndex = globalSentenceIndex,
                label = label,
                createdMs = System.currentTimeMillis(),
                anchorText = anchorText
            )
        )
    }

    fun observeBookmarks(documentId: Long) = db.bookmarkDao().observeForDocument(documentId)

    suspend fun deleteBookmark(id: Long) = db.bookmarkDao().delete(id)

    // ------------------------------------------------------------------ delete

    /**
     * Permanently deletes a document, its derived data, its page images and
     * its cached exports. Returns a report so the UI can announce any files
     * that could not be removed (TA-001A P1-11).
     */
    suspend fun deleteDocument(documentId: Long): DeleteReport {
        deleteDocumentCascade(db, documentId)
        var failed = 0
        if (!documentDir(documentId).deleteRecursively()) failed++
        val exportDir = exportDir(documentId)
        if (exportDir.exists() && !exportDir.deleteRecursively()) failed++
        return DeleteReport(failed)
    }

    /** Permanently deletes EVERYTHING Tobi has stored (Settings > Privacy). */
    suspend fun deleteAllData(): DeleteReport {
        db.bookmarkDao().deleteAll()
        db.readingEventDao().deleteAll()
        db.pageDao().deleteAll()
        db.documentDao().deleteAllDocuments()
        db.openHelper.writableDatabase.execSQL("DELETE FROM pages_fts")
        var failed = 0
        if (!File(context.filesDir, "documents").deleteRecursively()) failed++
        if (!exportsRoot().deleteRecursively()) failed++
        return DeleteReport(failed)
    }

    fun observeDocuments() = db.documentDao().observeAll()

    // ------------------------------------------------------------------ helpers

    private fun ocrLayoutJson(result: OcrPageResult, docId: Long): String? {
        // Legacy import path keeps pixel boxes (v1) — the v2 point encoding is
        // applied where the page size is known (see processPdfPages).
        val array = org.json.JSONArray()
        for (line in result.allLines) {
            if (line.text.isBlank()) continue
            array.put(
                org.json.JSONObject()
                    .put("t", line.text)
                    .put("x", line.box.left)
                    .put("y", line.box.top)
                    .put("w", line.box.width())
                    .put("h", line.box.height())
            )
        }
        return array.toString()
    }

    /** Keeps the FTS index in step with the pages of [documentId]. */
    private suspend fun syncFts(documentId: Long) {
        try {
            db.openHelper.writableDatabase.execSQL(
                "INSERT INTO pages_fts(rowid, content) SELECT rowid, text FROM pages WHERE documentId = ?",
                arrayOf(documentId)
            )
        } catch (_: Exception) {
        }
    }

    private fun pageEntity(
        documentId: Long,
        pageIndex: Int,
        text: String,
        imagePath: String?,
        imageWidth: Int,
        imageHeight: Int,
        layout: String?,
        fromOcr: Boolean,
        lowConfidence: Boolean,
        rawText: String? = null
    ) = PageEntity(
        documentId = documentId,
        pageIndex = pageIndex,
        text = text,
        rawText = rawText,
        imagePath = imagePath,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        layoutJson = layout,
        fromOcr = fromOcr,
        lowConfidence = lowConfidence
    )

    private suspend fun createDocumentShell(
        title: String,
        sourceType: String,
        pageCount: Int,
        originalFileName: String? = null
    ): Long {
        val now = System.currentTimeMillis()
        return db.documentDao().insertDocument(
            DocumentEntity(
                title = title, sourceType = sourceType, createdMs = now, lastOpenedMs = now,
                pageCount = pageCount, originalFileName = originalFileName
            )
        )
    }

    private fun cleanupFailedImport(docId: Long) {
        try {
            kotlinx.coroutines.runBlocking { deleteDocument(docId) }
        } catch (_: Exception) {
        }
    }

    private fun decodeForOcr(source: Source): Bitmap? {
        return when (source) {
            is Source.UriSource -> {
                val temp = File(context.cacheDir, "import-img-${System.nanoTime()}")
                try {
                    context.contentResolver.openInputStream(source.uri)?.use { input ->
                        FileOutputStream(temp).use { output -> input.copyTo(output) }
                    } ?: return null
                    if (temp.length() == 0L) return null
                    BitmapTools.decodeScaled(temp, rotationDegrees = BitmapTools.scanForExifRotation(temp))
                } catch (_: Exception) {
                    null
                } finally {
                    temp.delete()
                }
            }
            is Source.FileSource ->
                BitmapTools.decodeScaled(source.file, rotationDegrees = BitmapTools.scanForExifRotation(source.file))
        }
    }

    private fun guessTitle(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun timestampTitle(prefix: String): String {
        val fmt = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        return "$prefix ${fmt.format(Date())}"
    }

    private fun openRenderer(pdf: File): PdfRenderer? = try {
        val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        PdfRenderer(fd)
    } catch (_: Exception) {
        null
    }

    private fun renderPdfPage(renderer: PdfRenderer?, index: Int): Bitmap? {
        if (renderer == null) return null
        return try {
            renderer.openPage(index).use { page ->
                val scale = (2400f / maxOf(page.width, page.height)).coerceIn(1f, 3f)
                val width = (page.width * scale).toInt()
                val height = (page.height * scale).toInt()
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        } catch (_: Exception) {
            null
        }
    }
}
