package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
import com.lightworldtech.tobiassistant.data.db.PageEntity
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Accessible exports (core/contracts: IDocumentExporter v1).
 *
 * - Plain text: UTF-8, one "Page N" header per page.
 * - Searchable PDF: OCR'd pages keep the original page image with an invisible
 *   text layer positioned on the recognized line boxes (real selectable text);
 *   text pages are reflowed into a standard text PDF. The original document is
 *   never modified.
 */
class ExportService(private val context: Context, private val repository: DocumentRepository) {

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

    /**
     * Builds the searchable PDF into [target]. Returns false only if PDF
     * generation failed entirely (the caller surfaces an error).
     */
    suspend fun buildSearchablePdf(documentId: Long, target: File): Boolean {
        val document = repository.loadDocument(documentId)
            ?: throw ImportException(context.getString(com.lightworldtech.tobiassistant.R.string.error_generic))
        val pages = repository.pageEntities(documentId)
        val pdf = com.tom_roush.pdfbox.pdmodel.PDDocument()
        try {
            val byIndex = pages.associateBy { it.pageIndex }
            for (page in document.pages) {
                val entity = byIndex[page.pageIndex]
                val ok = if (entity?.imagePath != null && entity.layoutJson != null) {
                    tryImagePageWithInvisibleText(pdf, documentId, entity)
                } else false
                if (!ok) {
                    writeTextPages(pdf, page.text)
                }
            }
            FileOutputStream(target).use { pdf.save(it) }
            return true
        } finally {
            try { pdf.close() } catch (_: Exception) {}
        }
    }

    /** Image page + invisible OCR text layer. Returns false on any failure. */
    private fun tryImagePageWithInvisibleText(
        pdf: com.tom_roush.pdfbox.pdmodel.PDDocument,
        documentId: Long,
        entity: PageEntity
    ): Boolean {
        return try {
            val imageFile = File(repository.documentDir(documentId), entity.imagePath!!)
            if (!imageFile.exists()) return false
            val jpegBytes = imageFile.readBytes()

            // Page size: A4-ish, preserving the image aspect ratio.
            val imgW = entity.imageWidth.coerceAtLeast(1).toFloat()
            val imgH = entity.imageHeight.coerceAtLeast(1).toFloat()
            val maxW = 595f
            val maxH = 842f
            var drawW = maxW
            var drawH = maxW * imgH / imgW
            if (drawH > maxH) {
                drawH = maxH
                drawW = maxH * imgW / imgH
            }
            val page = com.tom_roush.pdfbox.pdmodel.PDPage(
                com.tom_roush.pdfbox.pdmodel.common.PDRectangle(drawW, drawH)
            )
            pdf.addPage(page)

            val content = com.tom_roush.pdfbox.pdmodel.PDPageContentStream(pdf, page)
            try {
                val xImage = com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject(
                    pdf,
                    ByteArrayInputStream(jpegBytes),
                    com.tom_roush.pdfbox.cos.COSName.DCT_DECODE,
                    8,
                    imgW.toInt(),
                    imgH.toInt(),
                    com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE
                )
                val marginX = (maxW - drawW) / 2f
                val marginY = (maxH - drawH) / 2f
                content.drawImage(xImage, marginX, marginY, drawW, drawH)

                // Invisible text layer ("3 Tr"): selectable and searchable,
                // but never drawn over the page image.
                val scaleX = drawW / imgW
                val scaleY = drawH / imgH
                val font = com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA
                val lines = JSONArray(entity.layoutJson ?: return true)
                content.beginText()
                try {
                    content.appendRawCommands("3 Tr\n")
                    for (i in 0 until lines.length()) {
                        val line = lines.getJSONObject(i)
                        val text = sanitize(line.optString("t", ""))
                        if (text.isEmpty()) continue
                        val x = line.optDouble("x", 0.0).toFloat()
                        val y = line.optDouble("y", 0.0).toFloat()
                        val h = line.optDouble("h", 0.0).toFloat()
                        val fontSize = (h * scaleY * 0.80f).coerceIn(4f, 36f)
                        val pdfX = marginX + x * scaleX
                        val pdfYFromBottom = marginY + drawH - (y + h) * scaleY
                        content.setFont(font, fontSize)
                        content.newLineAtOffset(pdfX, pdfYFromBottom)
                        // Shrink long lines so the invisible text stays inside the page.
                        val maxWidth = maxW - pdfX
                        val approxWidth = text.length * fontSize * 0.5f
                        val fit = if (approxWidth > maxWidth && approxWidth > 0) {
                            (text.length * (maxWidth / approxWidth)).toInt().coerceAtLeast(1)
                        } else text.length
                        content.showText(text.take(fit))
                        // Reset the offset for the next line.
                        content.newLineAtOffset(-pdfX, -pdfYFromBottom)
                    }
                } finally {
                    content.endText()
                }
            } finally {
                content.close()
            }
            true
        } catch (_: Exception) {
            // A single bad page must never abort the whole export.
            try { pdf.pages.lastOrNull()?.let { pdf.removePage(it) } } catch (_: Exception) {}
            false
        }
    }

    /** Reflowed visible text pages for native-text documents. */
    private fun writeTextPages(pdf: com.tom_roush.pdfbox.pdmodel.PDDocument, rawPageText: String) {
        val paragraphs = TextSegmenter.splitParagraphs(rawPageText)
        if (paragraphs.isEmpty()) {
            val blank = com.tom_roush.pdfbox.pdmodel.PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4)
            pdf.addPage(blank)
            return
        }
        val margin = 50f
        val fontSize = 11f
        val lineHeight = 15f
        val maxY = 842f - margin
        val contentWidth = 595f - 2 * margin
        val maxChars = (contentWidth / (fontSize * 0.5f)).toInt()

        var page: com.tom_roush.pdfbox.pdmodel.PDPage? = null
        var stream: com.tom_roush.pdfbox.pdmodel.PDPageContentStream? = null
        var y = 0f
        val font = com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA

        fun startPage() {
            page = com.tom_roush.pdfbox.pdmodel.PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4)
            pdf.addPage(page!!)
            stream = com.tom_roush.pdfbox.pdmodel.PDPageContentStream(pdf, page!!)
            y = maxY
        }

        fun endPage() {
            try { stream?.close() } catch (_: Exception) {}
            stream = null
        }

        startPage()
        for (paragraph in paragraphs) {
            for (line in wrap(paragraph, maxChars)) {
                if (y < margin) {
                    endPage()
                    startPage()
                }
                val s = stream ?: continue
                s.beginText()
                s.setFont(font, fontSize)
                s.newLineAtOffset(margin, y)
                s.showText(line)
                s.endText()
                y -= lineHeight
            }
            y -= lineHeight / 2f
        }
        endPage()
    }

    private fun wrap(text: String, maxChars: Int): List<String> {
        val words = sanitize(text).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "${current} $word"
            if (candidate.length > maxChars && current.isNotEmpty()) {
                lines.add(current.toString())
                current = StringBuilder(word.take(maxChars))
            } else {
                current = StringBuilder(candidate)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    /**
     * Maps the PDF base font (WinAnsi) safely: Ghanaian Latin letters used in
     * names (Ɛ, Ɔ, …) are transliterated, unsupported characters are dropped.
     */
    private fun sanitize(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            val mapped = when (c) {
                'ɛ', 'ǝ', 'ə' -> 'e'; 'Ɛ', 'Ǝ' -> 'E'
                'ɔ' -> 'o'; 'Ɔ' -> 'O'
                'ɛ́' -> 'e'
                'ḥ', 'ḫ' -> 'h'
                '’', '\u2019', '\u2018', '‘' -> '\''
                '“', '”' -> '"'
                '–', '—' -> '-'
                '…' -> "..."
                else -> c
            }
            when (mapped) {
                is String -> sb.append(mapped)
                is Char -> when {
                    mapped.code in 32..126 -> sb.append(mapped)
                    mapped.code in 160..255 -> sb.append(mapped) // Latin-1 supplement is WinAnsi-safe
                    else -> {}
                }
            }
        }
        return sb.toString()
    }

    companion object {
        /** Cache location for a finished export, ready for sharing. */
        fun exportCacheFile(context: Context, name: String): File {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            return File(dir, name)
        }
    }
}
