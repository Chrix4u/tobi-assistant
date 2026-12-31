package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.data.db.PageEntity
import com.lightworldtech.tobiassistant.domain.PdfLayoutMath
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream

/** Export outcome: problems are reported, never silent (TA-001A P0-2/P0-4). */
data class ExportResult(
    /** Lines whose characters the embedded font could not represent; they
     * were exported with an ASCII fallback transcription instead. */
    val fallbackLines: Int
)

/**
 * Accessible exports (core/contracts: IDocumentExporter v1).
 *
 * - Plain text: UTF-8, one "Page N" header per page.
 * - Searchable PDF: OCR'd pages keep the original page image fitted and
 *   CENTERED on an A4 page (never cropped — P0-3) with an invisible text
 *   layer (3 Tr) positioned on the recognized line boxes. Text pages are
 *   reflowed. The invisible layer and the reflowed text use an embedded
 *   Unicode font (DejaVu Sans, Identity-H), so Ghanaian letters (Ɛ, Ɔ),
 *   ¢ and typographic quotes survive (P0-4). Long lines shrink to fit and
 *   stack if needed — no recognized characters are ever discarded to fit
 *   a line width (P0-2). The original document is never modified.
 */
class ExportService(private val context: Context, private val repository: DocumentRepository) {

    private val a4 = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(
        PdfLayoutMath.PAGE_WIDTH, PdfLayoutMath.PAGE_HEIGHT
    )

    // ------------------------------------------------------------- plain text

    fun buildPlainText(document: TobiDocument): String {
        val sb = StringBuilder()
        sb.appendLine(document.title)
        sb.appendLine()
        for (page in document.pages) {
            sb.appendLine("Page ${page.pageIndex + 1}")
            sb.appendLine()
            sb.appendLine(page.text.trim())
            sb.appendLine()
        }
        return sb.toString()
    }

    // ------------------------------------------------------------- searchable PDF

    /** Builds the searchable PDF into [target], reporting fallback usage. */
    suspend fun buildSearchablePdf(documentId: Long, target: File): ExportResult {
        val document = repository.loadDocument(documentId)
            ?: throw ImportException(context.getString(R.string.error_generic))
        val pages = repository.pageEntities(documentId)
        val pdf = com.tom_roush.pdfbox.pdmodel.PDDocument()
        var fallbackLines = 0
        try {
            // Embedded Unicode font (subset) — P0-4.
            val font = context.assets.open("fonts/DejaVuSans.ttf").use { input ->
                com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(pdf, input, true)
            }
            val byIndex = pages.associateBy { it.pageIndex }
            for (page in document.pages) {
                val entity = byIndex[page.pageIndex]
                val isImagePage = entity?.imagePath != null && entity.layoutJson != null
                if (isImagePage) {
                    try {
                        val imageFile = File(repository.documentDir(documentId), entity!!.imagePath!!)
                        if (imageFile.exists()) {
                            fallbackLines += addImagePage(pdf, font, documentId, entity)
                            continue
                        }
                    } catch (_: Exception) {
                        // fall through to the reflowed text path below
                    }
                }
                fallbackLines += addTextPages(pdf, font, page.text)
            }
            FileOutputStream(target).use { pdf.save(it) }
            return ExportResult(fallbackLines)
        } finally {
            try { pdf.close() } catch (_: Exception) {}
        }
    }

    /**
     * Image page + invisible OCR text layer on a centered A4-fitted image.
     * Every recognized character is emitted (P0-2); lines the font cannot
     * represent fall back to an ASCII transcription and are counted.
     */
    private fun addImagePage(
        pdf: com.tom_roush.pdfbox.pdmodel.PDDocument,
        font: com.tom_roush.pdfbox.pdmodel.font.PDType0Font,
        documentId: Long,
        entity: PageEntity
    ): Int {
        var fallbackLines = 0
        val imageFile = File(repository.documentDir(documentId), entity.imagePath!!)
        val jpegBytes = imageFile.readBytes()
        val imgW = entity.imageWidth.coerceAtLeast(1).toFloat()
        val imgH = entity.imageHeight.coerceAtLeast(1).toFloat()

        // A4 page; the image is fitted inside it, centered — no cropping (P0-3).
        val fit = PdfLayoutMath.fitPage(imgW.toInt(), imgH.toInt())
        val page = com.tom_roush.pdfbox.pdmodel.PDPage(a4)
        pdf.addPage(page)

        val content = PDPageContentStream(pdf, page)
        try {
            val xImage = com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject(
                pdf,
                java.io.ByteArrayInputStream(jpegBytes),
                com.tom_roush.pdfbox.cos.COSName.DCT_DECODE,
                8,
                imgW.toInt(),
                imgH.toInt(),
                com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE
            )
            content.drawImage(xImage, fit.marginX, fit.marginY, fit.drawWidth, fit.drawHeight)

            val scaleX = fit.drawWidth / imgW
            val scaleY = fit.drawHeight / imgH
            val lines = parseLayout(entity.layoutJson ?: return 0)

            for (line in lines) {
                val text = line.text.trim()
                if (text.isEmpty()) continue

                // Decide the font capability for this line up front: if the
                // font has no glyph for any character, fall back to an ASCII
                // transcription and COUNT it (never silently drop).
                var emitText = text
                if (!fontCanRender(font, text)) {
                    emitText = asciiFallback(text)
                    fallbackLines++
                    if (emitText.isEmpty()) continue
                }

                var fontSize = (line.height * scaleY * PdfLayoutMath.LINE_HEIGHT_FONT_FACTOR)
                    .coerceIn(PdfLayoutMath.MIN_INVISIBLE_FONT_SIZE, PdfLayoutMath.MAX_INVISIBLE_FONT_SIZE)
                val x = fit.marginX + line.x * scaleX
                val available = (PdfLayoutMath.PAGE_WIDTH - x).coerceAtLeast(8f)
                val baseWidth = measuredWidth(font, emitText, fontSize)
                if (baseWidth > available) {
                    fontSize = PdfLayoutMath.fitFontSize(baseWidth, fontSize, available)
                }

                var y = fit.marginY + fit.drawHeight - (line.y + line.height) * scaleY
                content.beginText()
                try {
                    content.appendRawCommands("3 Tr\n") // invisible, but selectable/searchable
                    val segments = if (measuredWidth(font, emitText, fontSize) <= available) {
                        listOf(emitText)
                    } else {
                        // Still too wide at the minimum size: stack segments
                        // below the line — nothing is truncated (P0-2).
                        stackSegments(font, emitText, fontSize, available)
                    }
                    for ((index, segment) in segments.withIndex()) {
                        if (index > 0) y -= PdfLayoutMath.stackStep(fontSize)
                        val yPos = y.coerceAtLeast(2f)
                        content.setFont(font, fontSize)
                        content.newLineAtOffset(x, yPos)
                        content.showText(segment)
                        // Reset the offset so the next segment is placed absolutely.
                        content.newLineAtOffset(-x, -yPos)
                    }
                } finally {
                    content.endText()
                }
            }
        } finally {
            content.close()
        }
        return fallbackLines
    }

    /**
     * Reflowed visible text pages for native-text and hybrid documents.
     * Wrapping uses real glyph metrics; words longer than a line hard-break
     * without losing characters; empty pages still emit a page (P0-5).
     */
    private fun addTextPages(
        pdf: com.tom_roush.pdfbox.pdmodel.PDDocument,
        font: com.tom_roush.pdfbox.pdmodel.font.PDType0Font,
        rawPageText: String
    ): Int {
        var fallbackLines = 0
        val paragraphs = TextSegmenter.splitParagraphs(rawPageText)
        val margin = 50f
        val fontSize = 11f
        val lineHeight = 15f
        val maxWidth = PdfLayoutMath.PAGE_WIDTH - 2 * margin

        var page = newPage(pdf)
        var stream = PDPageContentStream(pdf, page)
        var y = PdfLayoutMath.PAGE_HEIGHT - margin

        fun closePage() {
            try { stream.close() } catch (_: Exception) {}
        }
        fun startPage() {
            page = newPage(pdf)
            stream = PDPageContentStream(pdf, page)
            y = PdfLayoutMath.PAGE_HEIGHT - margin
        }
        fun emitLine(text: String) {
            if (y < margin) {
                closePage()
                startPage()
            }
            stream.beginText()
            stream.setFont(font, fontSize)
            stream.newLineAtOffset(margin, y)
            stream.showText(text)
            stream.endText()
            y -= lineHeight
        }

        if (paragraphs.isEmpty()) {
            // Empty page: still emitted so page numbering is preserved (P0-5).
            closePage()
            return 0
        }

        for (paragraph in paragraphs) {
            var text = paragraph
            if (!fontCanRender(font, text)) {
                text = asciiFallback(paragraph)
                fallbackLines++
            }
            for (lineText in wrapMeasured(font, text, fontSize, maxWidth)) {
                emitLine(lineText)
            }
            y -= lineHeight / 2f
        }
        closePage()
        return fallbackLines
    }

    private fun newPage(pdf: com.tom_roush.pdfbox.pdmodel.PDDocument): com.tom_roush.pdfbox.pdmodel.PDPage {
        val page = com.tom_roush.pdfbox.pdmodel.PDPage(a4)
        pdf.addPage(page)
        return page
    }

    // ------------------------------------------------------------- text helpers

    private fun parseLayout(layoutJson: String): List<LayoutLine> {
        val result = mutableListOf<LayoutLine>()
        return try {
            val array = JSONArray(layoutJson)
            for (i in 0 until array.length()) {
                val line = array.optJSONObject(i) ?: continue
                val text = line.optString("t", "").trim()
                if (text.isEmpty()) continue
                result.add(
                    LayoutLine(
                        text = text,
                        x = line.optDouble("x", 0.0).toFloat(),
                        y = line.optDouble("y", 0.0).toFloat(),
                        height = line.optDouble("h", 0.0).toFloat()
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private data class LayoutLine(val text: String, val x: Float, val y: Float, val height: Float)

    /** True when the embedded font has a glyph for every character. */
    private fun fontCanRender(font: com.tom_roush.pdfbox.pdmodel.font.PDType0Font, text: String): Boolean {
        return try {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                font.getStringWidth(String(Character.toChars(cp)))
                i += Character.charCount(cp)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun measuredWidth(
        font: com.tom_roush.pdfbox.pdmodel.font.PDType0Font,
        text: String,
        fontSize: Float
    ): Float = try {
        font.getStringWidth(text) / 1000f * fontSize
    } catch (_: Exception) {
        text.length * fontSize * 0.5f
    }

    /**
     * Greedy segmentation by real glyph widths: every character is emitted
     * exactly once across the stacked segments (P0-2).
     */
    private fun stackSegments(
        font: com.tom_roush.pdfbox.pdmodel.font.PDType0Font,
        text: String,
        fontSize: Float,
        available: Float
    ): List<String> {
        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var width = 0f
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chars = Character.charCount(cp)
            val piece = String(Character.toChars(cp))
            val pieceWidth = measuredWidth(font, piece, fontSize)
            if (width + pieceWidth > available && current.isNotEmpty()) {
                segments.add(current.toString())
                current.setLength(0)
                width = 0f
            }
            current.append(piece)
            width += pieceWidth
            i += chars
        }
        if (current.isNotEmpty()) segments.add(current.toString())
        return segments
    }

    /** Word wrap by real glyph widths; over-long words hard-break (P0-2). */
    private fun wrapMeasured(
        font: com.tom_roush.pdfbox.pdmodel.font.PDType0Font,
        text: String,
        fontSize: Float,
        maxWidth: Float
    ): List<String> {
        val lines = mutableListOf<String>()
        val words = text.split(" ").filter { it.isNotEmpty() }
        val spaceWidth = measuredWidth(font, " ", fontSize)
        val current = StringBuilder()
        var width = 0f

        fun flush() {
            if (current.isNotEmpty()) {
                lines.add(current.toString())
                current.setLength(0)
                width = 0f
            }
        }

        for (word in words) {
            val wordWidth = measuredWidth(font, word, fontSize)
            if (wordWidth > maxWidth) {
                flush()
                // Hard-break the over-long word; all characters preserved.
                var i = 0
                while (i < word.length) {
                    val cp = word.codePointAt(i)
                    val chars = Character.charCount(cp)
                    val piece = String(Character.toChars(cp))
                    val pieceWidth = measuredWidth(font, piece, fontSize)
                    if (width + pieceWidth > maxWidth && current.isNotEmpty()) {
                        flush()
                    }
                    current.append(piece)
                    width += pieceWidth
                    i += chars
                }
                flush()
                continue
            }
            val addition = if (current.isEmpty()) wordWidth else width + spaceWidth + wordWidth
            if (addition > maxWidth && current.isNotEmpty()) {
                flush()
                current.append(word)
                width = wordWidth
            } else {
                if (current.isNotEmpty()) {
                    current.append(' ')
                    width += spaceWidth
                }
                current.append(word)
                width = addition
            }
        }
        flush()
        return lines
    }

    /**
     * Last-resort transcription for characters the embedded font cannot
     * render (counted and reported by ExportResult, never silent).
     */
    private fun asciiFallback(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                in 0x20..0x7E -> sb.append(cp.toChar())
                0x0190 -> sb.append('E')      // Ɛ
                0x0186 -> sb.append('O')      // Ɔ
                0x025B -> sb.append('e')      // ɛ
                0x0254 -> sb.append('o')      // ɔ
                0x0259 -> sb.append('e')      // ə
                0x00A2 -> sb.append("GHS")    // ¢ -> Ghana cedis, ASCII-safe
                0x2018, 0x2019 -> sb.append('\'')
                0x201C, 0x201D -> sb.append('"')
                0x2013, 0x2014 -> sb.append('-')
                0x2026 -> sb.append("...")
                else -> {
                    val c = cp.toChar()
                    if (cp < 256) sb.append(c) else sb.append('?')
                }
            }
        }
        return sb.toString()
    }

    companion object {
        /** Per-document cache location for finished exports (TA-001A P1-11). */
        fun exportCacheFile(repository: DocumentRepository, documentId: Long, name: String): File {
            val dir = repository.exportDir(documentId)
            return File(dir, name)
        }
    }
}
