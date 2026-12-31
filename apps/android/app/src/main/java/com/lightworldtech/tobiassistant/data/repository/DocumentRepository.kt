package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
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
import com.lightworldtech.tobiassistant.domain.ImportPolicy
import com.lightworldtech.tobiassistant.domain.ImportSummary
import com.lightworldtech.tobiassistant.domain.NativeOcrMerger
import com.lightworldtech.tobiassistant.domain.OcrEngine
import com.lightworldtech.tobiassistant.domain.OcrPageResult
import com.lightworldtech.tobiassistant.domain.OrientationPolicy
import com.lightworldtech.tobiassistant.domain.PageKind
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import com.lightworldtech.tobiassistant.domain.TobiPage
import com.lightworldtech.tobiassistant.ocr.BitmapTools
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Recoverable import failure with a user-presentable message. */
class ImportException(message: String) : Exception(message)

/** Import outcome: the new document id plus per-page statistics (TA-001A P0-5/P0-6). */
data class ImportResult(val documentId: Long, val summary: ImportSummary)

/** Deletion outcome: derived files that could not be removed are REPORTED (TA-001A P1-11). */
data class DeleteReport(val filesFailedToDelete: Int)

/**
 * The import pipeline: turns images, PDFs and camera captures into stored,
 * readable Tobi documents. Everything runs on this device; nothing is uploaded.
 *
 * PDF pages are classified per page (TA-001A P0-1):
 *   native text  -> extracted directly, no OCR;
 *   hybrid       -> native text preserved + embedded image text recognized
 *                   and merged without duplicates;
 *   scanned      -> rendered and OCR'd like a photo;
 *   empty        -> stored as an empty page (numbering preserved, reported).
 *
 * Photos whose first OCR pass recognizes almost nothing are retried at 90°,
 * 180° and 270° and the best pass is kept (TA-001A P1-13).
 *
 * Every page is stored even when rendering or recognition fails; failures
 * are counted and surfaced with accessible announcements, never skipped
 * silently (TA-001A P0-5).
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

    // ------------------------------------------------------------------ import

    suspend fun importImages(uris: List<Uri>, progress: ProgressListener): ImportResult {
        if (uris.isEmpty()) throw ImportException(context.getString(R.string.import_empty_file))
        val title = guessTitle(uris.first()) ?: timestampTitle("Image")
        return importBitmapSources(
            sources = uris.map { Source.UriSource(it) },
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
        data class UriSource(val uri: Uri) : Source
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
            for ((index, source) in sources.withIndex()) {
                progress.onPage(index + 1, sources.size)
                val bitmap = decodeForOcr(source)
                if (bitmap == null) {
                    // Unreadable input: keep the page (numbering), report it.
                    db.pageDao().insertPages(
                        listOf(pageEntity(docId, index, "", null, 0, 0, null, fromOcr = false, lowConfidence = false))
                    )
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
                db.pageDao().insertPages(
                    listOf(
                        pageEntity(
                            docId, index, storedText,
                            if (saved) imagePath else null,
                            result.width, result.height,
                            layoutToJson(result), fromOcr = true, lowConfidence = result.lowConfidence
                        )
                    )
                )
                if (finalBitmap !== enhanced && finalBitmap !== bitmap) finalBitmap.recycle()
                if (enhanced !== bitmap) enhanced.recycle()
            }
        } catch (e: Exception) {
            cleanupFailedImport(docId)
            throw e
        }
        return ImportResult(docId, summary)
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
            importPdfFile(cached, title, progress).also { result ->
                // Keep a copy of the original inside the document directory
                // so re-exports and sharing never need the SAF source again.
                cached.copyTo(File(documentDir(result.documentId), "original.pdf"), overwrite = true)
                cached.delete()
            }
        } catch (e: Exception) {
            cached.delete()
            throw e
        }
    }

    private suspend fun importPdfFile(pdf: File, title: String, progress: ProgressListener): ImportResult {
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
                // Loads with an empty user password, but Android's renderer
                // cannot display encrypted pages: explicit error, not "corrupt".
                throw ImportException(context.getString(R.string.import_pdf_password))
            }
            val pageCount = document.numberOfPages
            if (pageCount <= 0) throw ImportException(context.getString(R.string.import_empty_file))
            val docId = createDocumentShell(title, "pdf", pageCount)
            val dir = documentDir(docId)
            val summary = ImportSummary().apply { totalPages = pageCount }
            val entities = mutableListOf<PageEntity>()
            val stripper = com.tom_roush.pdfbox.text.PDFTextStripper()
            val renderer = openRenderer(pdf)
            try {
                for (i in 0 until pageCount) {
                    progress.onPage(i + 1, pageCount)
                    stripper.startPage = i + 1
                    stripper.endPage = i + 1
                    val nativeText = try { stripper.getText(document) } catch (_: Exception) { "" }
                    val hasContentImage = pageHasContentImages(document, i)
                    when (ImportPolicy.classify(nativeText.trim().length, hasContentImage)) {
                        PageKind.NATIVE_TEXT -> {
                            entities.add(
                                pageEntity(docId, i, TextSegmenter.normalize(nativeText), null, 0, 0, null, fromOcr = false, lowConfidence = false)
                            )
                        }
                        PageKind.HYBRID -> {
                            summary.hybridPages++
                            val rendered = renderPdfPage(renderer, i)
                            if (rendered == null) {
                                // Native text is intact; the image text could not be read.
                                entities.add(pageEntity(docId, i, TextSegmenter.normalize(nativeText), null, 0, 0, null, fromOcr = false, lowConfidence = false))
                                summary.unreadablePages++
                                continue
                            }
                            val enhanced = BitmapTools.enhanceContrast(rendered)
                            val result = try {
                                ocr.recognize(enhanced)
                            } catch (e: Exception) {
                                entities.add(pageEntity(docId, i, TextSegmenter.normalize(nativeText), null, 0, 0, null, fromOcr = false, lowConfidence = false))
                                summary.unreadablePages++
                                if (enhanced !== rendered) enhanced.recycle()
                                continue
                            }
                            // Native text first, then unique image text (P0-1).
                            val imageText = NativeOcrMerger.extractImageText(nativeText, result.allLines.map { it.text })
                            val merged = NativeOcrMerger.merge(TextSegmenter.normalize(nativeText), imageText)
                            entities.add(
                                pageEntity(docId, i, merged, null, 0, 0, null, fromOcr = false, lowConfidence = result.lowConfidence)
                            )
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
                            entities.add(
                                pageEntity(
                                    docId, i, result.fullText,
                                    if (saved) imagePath else null,
                                    result.width, result.height,
                                    layoutToJson(result), fromOcr = true, lowConfidence = result.lowConfidence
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
            return ImportResult(docId, summary)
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

    // ------------------------------------------------------------------ access

    suspend fun loadDocument(documentId: Long): TobiDocument? {
        val entity = db.documentDao().getById(documentId) ?: return null
        val pages = db.pageDao().forDocument(documentId)
        val tobiPages = pages.map { page ->
            val paragraphs = if (page.fromOcr) {
                // OCR blocks already approximate visual paragraphs.
                page.text.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                TextSegmenter.splitParagraphs(page.text)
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
                lowConfidence = page.lowConfidence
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
        documentDir(documentId).listFiles()?.firstOrNull { it.name.startsWith("original") }

    suspend fun saveReadingPosition(documentId: Long, sentenceIndex: Int) {
        db.documentDao().updateProgress(documentId, System.currentTimeMillis(), sentenceIndex)
    }

    suspend fun markOpened(documentId: Long) {
        val entity = db.documentDao().getById(documentId) ?: return
        db.documentDao().updateDocument(entity.copy(lastOpenedMs = System.currentTimeMillis()))
    }

    // ------------------------------------------------------------------ bookmarks

    suspend fun addBookmark(
        documentId: Long,
        pageIndex: Int,
        paragraphIndex: Int,
        sentenceIndex: Int,
        globalSentenceIndex: Int,
        label: String
    ): Long {
        return db.bookmarkDao().insert(
            BookmarkEntity(
                documentId = documentId,
                pageIndex = pageIndex,
                paragraphIndex = paragraphIndex,
                sentenceIndex = sentenceIndex,
                globalSentenceIndex = globalSentenceIndex,
                label = label,
                createdMs = System.currentTimeMillis()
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
        db.pageDao().deleteAll()
        db.documentDao().deleteAllDocuments()
        var failed = 0
        if (!File(context.filesDir, "documents").deleteRecursively()) failed++
        if (!exportsRoot().deleteRecursively()) failed++
        return DeleteReport(failed)
    }

    fun observeDocuments() = db.documentDao().observeAll()

    // ------------------------------------------------------------------ helpers

    private fun pageEntity(
        documentId: Long,
        pageIndex: Int,
        text: String,
        imagePath: String?,
        imageWidth: Int,
        imageHeight: Int,
        layoutJson: String?,
        fromOcr: Boolean,
        lowConfidence: Boolean
    ) = PageEntity(
        documentId = documentId,
        pageIndex = pageIndex,
        text = text,
        imagePath = imagePath,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        layoutJson = layoutJson,
        fromOcr = fromOcr,
        lowConfidence = lowConfidence
    )

    private suspend fun createDocumentShell(title: String, sourceType: String, pageCount: Int): Long {
        val now = System.currentTimeMillis()
        return db.documentDao().insertDocument(
            DocumentEntity(title = title, sourceType = sourceType, createdMs = now, lastOpenedMs = now, pageCount = pageCount)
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

    private fun layoutToJson(result: OcrPageResult): String {
        val array = JSONArray()
        for (line in result.allLines) {
            if (line.text.isBlank()) continue
            array.put(
                JSONObject()
                    .put("t", line.text)
                    .put("x", line.box.left)
                    .put("y", line.box.top)
                    .put("w", line.box.width())
                    .put("h", line.box.height())
            )
        }
        return array.toString()
    }
}
