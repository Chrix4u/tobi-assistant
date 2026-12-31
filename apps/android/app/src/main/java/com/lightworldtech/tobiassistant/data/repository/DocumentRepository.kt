package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.lightworldtech.tobiassistant.data.db.BookmarkEntity
import com.lightworldtech.tobiassistant.data.db.DocumentEntity
import com.lightworldtech.tobiassistant.data.db.DocumentsDatabase
import com.lightworldtech.tobiassistant.data.db.PageEntity
import com.lightworldtech.tobiassistant.data.db.deleteDocumentCascade
import com.lightworldtech.tobiassistant.domain.OcrEngine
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

/**
 * The import pipeline: turns images, PDFs and camera captures into stored,
 * readable Tobi documents. Everything runs on this device; nothing is uploaded.
 *
 * Pipeline per page:
 *   images/captures -> orient (EXIF) -> contrast enhance -> OCR -> paragraphs
 *   PDFs            -> native text extraction; pages with no embedded text are
 *                      rendered and OCR'd like scans.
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

    suspend fun importImages(uris: List<Uri>, progress: ProgressListener): Long {
        if (uris.isEmpty()) throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_empty_file))
        val title = guessTitle(uris.first()) ?: timestampTitle("Image")
        return importBitmapSources(
            sources = uris.map { Source.UriSource(it) },
            title = title,
            sourceType = "image",
            progress = progress
        )
    }

    suspend fun importCameraCaptures(jpegFiles: List<File>, progress: ProgressListener): Long {
        if (jpegFiles.isEmpty()) throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_empty_file))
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
    ): Long {
        val docId = createDocumentShell(title, sourceType, sources.size)
        val dir = documentDir(docId)
        try {
            for ((index, source) in sources.withIndex()) {
                progress.onPage(index + 1, sources.size)
                val bitmap = decodeForOcr(source) ?: throw ImportException(
                    context.getString(com.lightworldtech.tobiassistant.R.string.import_corrupt_file)
                )
                val enhanced = BitmapTools.enhanceContrast(bitmap)
                val result = ocr.recognize(enhanced)
                val imagePath = "page-$index.jpg"
                BitmapTools.saveJpeg(enhanced, File(dir, imagePath))
                val layout = layoutToJson(result)
                db.pageDao().insertPages(
                    listOf(
                        PageEntity(
                            documentId = docId,
                            pageIndex = index,
                            text = result.fullText,
                            imagePath = imagePath,
                            imageWidth = result.width,
                            imageHeight = result.height,
                            layoutJson = layout,
                            fromOcr = true
                        )
                    )
                )
            }
        } catch (e: Exception) {
            cleanupFailedImport(docId)
            throw e
        }
        return docId
    }

    suspend fun importPdf(uri: Uri, progress: ProgressListener): Long {
        // Copy to a private file first: PdfRenderer and PDFBox both need a
        // seekable local file, and SAF streams are not reliably seekable.
        val cached = File(context.cacheDir, "import-${System.currentTimeMillis()}.pdf")
        val size = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(cached).use { output -> input.copyTo(output) }
            } ?: throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_unsupported_type))
            cached.length()
        } catch (e: ImportException) {
            cached.delete(); throw e
        } catch (e: Exception) {
            cached.delete(); throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_corrupt_file))
        }
        if (size == 0L) {
            cached.delete()
            throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_empty_file))
        }

        val title = guessTitle(uri)?.removeSuffix(".pdf") ?: timestampTitle("Document")
        return try {
            importPdfFile(cached, title, progress).also { docId ->
                // Keep a copy of the original inside the document directory
                // so re-exports and sharing never need the SAF source again.
                cached.copyTo(File(documentDir(docId), "original.pdf"), overwrite = true)
                cached.delete()
            }
        } catch (e: Exception) {
            cached.delete()
            throw e
        }
    }

    private suspend fun importPdfFile(pdf: File, title: String, progress: ProgressListener): Long {
        val doc = try {
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(pdf)
        } catch (e: Exception) {
            throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_corrupt_file))
        }
        doc.use { document ->
            val pageCount = document.numberOfPages
            if (pageCount <= 0) throw ImportException(
                context.getString(com.lightworldtech.tobiassistant.R.string.import_empty_file)
            )
            val docId = createDocumentShell(title, "pdf", pageCount)
            val dir = documentDir(docId)
            val entities = mutableListOf<PageEntity>()
            val stripper = com.tom_roush.pdfbox.text.PDFTextStripper()
            val renderer = openRenderer(pdf)
            try {
                for (i in 0 until pageCount) {
                    progress.onPage(i + 1, pageCount)
                    stripper.startPage = i + 1
                    stripper.endPage = i + 1
                    val nativeText = try { stripper.getText(document) } catch (_: Exception) { "" }
                    if (nativeText.trim().length >= MIN_NATIVE_TEXT) {
                        entities.add(
                            PageEntity(
                                documentId = docId,
                                pageIndex = i,
                                text = TextSegmenter.normalize(nativeText),
                                fromOcr = false
                            )
                        )
                    } else {
                        // Scanned page: render and OCR it.
                        val bitmap = renderPdfPage(renderer, i) ?: continue
                        val enhanced = BitmapTools.enhanceContrast(bitmap)
                        val result = ocr.recognize(enhanced)
                        val imagePath = "page-$i.jpg"
                        BitmapTools.saveJpeg(enhanced, File(dir, imagePath))
                        entities.add(
                            PageEntity(
                                documentId = docId,
                                pageIndex = i,
                                text = result.fullText,
                                imagePath = imagePath,
                                imageWidth = result.width,
                                imageHeight = result.height,
                                layoutJson = layoutToJson(result),
                                fromOcr = true
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                cleanupFailedImport(docId)
                throw e
            } finally {
                renderer?.close()
            }
            if (entities.isEmpty()) {
                cleanupFailedImport(docId)
                throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.import_empty_file))
            }
            db.pageDao().insertPages(entities)
            return docId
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
                fromOcr = page.fromOcr
            )
        }
        return TobiDocument(entity.id, entity.title, tobiPages)
    }

    suspend fun pageEntities(documentId: Long): List<PageEntity> =
        db.pageDao().forDocument(documentId)

    fun documentDir(documentId: Long): File =
        File(File(context.filesDir, "documents"), documentId.toString()).apply { mkdirs() }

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

    /** Permanently deletes a document, its derived data and its files. */
    suspend fun deleteDocument(documentId: Long) {
        deleteDocumentCascade(db, documentId)
        documentDir(documentId).deleteRecursively()
    }

    /** Permanently deletes EVERYTHING Tobi has stored (Settings > Privacy). */
    suspend fun deleteAllData() {
        db.bookmarkDao().deleteAll()
        db.pageDao().deleteAll()
        db.documentDao().deleteAllDocuments()
        File(context.filesDir, "documents").deleteRecursively()
    }

    fun observeDocuments() = db.documentDao().observeAll()

    // ------------------------------------------------------------------ helpers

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

    private fun layoutToJson(result: com.lightworldtech.tobiassistant.domain.OcrPageResult): String {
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

    companion object {
        const val MIN_NATIVE_TEXT = 30 // chars; below this a PDF page is treated as scanned
    }
}
