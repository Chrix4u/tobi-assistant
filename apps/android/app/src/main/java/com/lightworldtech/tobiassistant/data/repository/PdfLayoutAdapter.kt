package com.lightworldtech.tobiassistant.data.repository

import com.lightworldtech.tobiassistant.domain.BlockKind
import com.lightworldtech.tobiassistant.domain.LayoutLine
import com.lightworldtech.tobiassistant.domain.LineKind
import com.lightworldtech.tobiassistant.domain.OcrLine
import com.lightworldtech.tobiassistant.domain.PageBlock
import com.lightworldtech.tobiassistant.domain.PageLineBox
import com.lightworldtech.tobiassistant.domain.TextAtom
import com.lightworldtech.tobiassistant.domain.TextLayoutEngine
import org.json.JSONArray
import org.json.JSONObject

/**
 * TA-001A §1: PDFBox adapter + layout-JSON codec.
 *
 * The stripper collects per-glyph TextPositions (pen-advance intervals,
 * top-down baselines) and the shared Kotlin TextLayoutEngine twin performs
 * the layout reconstruction — identical to the .NET pipeline on Windows.
 *
 * Layout JSON v2 (object) carries the engine's lines and blocks in PDF
 * points with a top-down origin, plus the page size in points so the
 * original view can scale overlay boxes. Legacy rows (v1, array of OCR
 * lines in pixels) remain readable.
 */
class LayoutPdfTextStripper : com.tom_roush.pdfbox.text.PDFTextStripper() {

    val atoms = mutableListOf<TextAtom>()

    init {
        setSortByPosition(true)
    }

    override fun writeString(text: String?, positions: List<com.tom_roush.pdfbox.text.TextPosition>) {
        for (position in positions) {
            val s = position.unicode ?: continue
            if (s.isEmpty()) continue
            atoms.add(
                TextAtom(
                    text = s,
                    x = position.xDirAdj.toDouble(),
                    endX = (position.xDirAdj + position.widthDirAdj).toDouble(),
                    baseline = position.yDirAdj.toDouble(),
                    fontSize = if (position.fontSizeInPt > 0f) position.fontSizeInPt.toDouble() else 12.0,
                    fontName = try { position.font?.name } catch (_: Exception) { null }
                )
            )
        }
    }
}

/** Extracts one page's layout from an open PDFBox document. */
fun extractPdfPageLayout(
    document: com.tom_roush.pdfbox.pdmodel.PDDocument,
    pageIndex: Int,
    stripper: LayoutPdfTextStripper
): TextLayoutEngine.PageLayout {
    val page = document.getPage(pageIndex)
    val box = page.mediaBox
    val rotation = page.rotation
    val width = if (rotation == 90 || rotation == 270) box.height.toDouble() else box.width.toDouble()
    val height = if (rotation == 90 || rotation == 270) box.width.toDouble() else box.height.toDouble()
    stripper.atoms.clear()
    stripper.startPage = pageIndex + 1
    stripper.endPage = pageIndex + 1
    try {
        stripper.getText(document)
    } catch (_: Exception) {
        // fall through: whatever atoms were collected before the failure
        // still describe the layer; unreliability handling takes over.
    }
    return TextLayoutEngine.analyze(stripper.atoms, width, height)
}

// ------------------------------------------------------------------ JSON v2

object PageLayoutJson {

    fun encode(
        layout: TextLayoutEngine.PageLayout,
        pageWidth: Double,
        pageHeight: Double
    ): String {
        val root = JSONObject()
        root.put("v", 2)
        root.put("pw", pageWidth)
        root.put("ph", pageHeight)
        val lines = JSONArray()
        layout.lines.forEach { line ->
            lines.put(
                JSONObject()
                    .put("t", line.text)
                    .put("x", line.x)
                    .put("y", line.top)
                    .put("w", line.width)
                    .put("h", line.height)
                    .put("s", line.fontSize)
                    .put("k", line.kind.ordinal)
            )
        }
        root.put("lines", lines)
        val blocks = JSONArray()
        layout.blocks.forEach { block ->
            blocks.put(
                JSONObject()
                    .put("k", block.kind.ordinal)
                    .put("t", block.text)
                    .put("fl", block.firstLineIndex)
            )
        }
        root.put("blocks", blocks)
        return root.toString()
    }

    /** Encodes OCR lines (pixel boxes) into v2 point boxes. */
    fun encodeOcrLines(
        lines: List<OcrLine>,
        bitmapWidth: Int,
        bitmapHeight: Int,
        pageWidth: Double,
        pageHeight: Double
    ): String {
        val sx = if (bitmapWidth > 0) pageWidth / bitmapWidth else 1.0
        val sy = if (bitmapHeight > 0) pageHeight / bitmapHeight else 1.0
        val root = JSONObject()
        root.put("v", 2)
        root.put("pw", pageWidth)
        root.put("ph", pageHeight)
        val array = JSONArray()
        lines.filter { it.text.isNotBlank() }.forEach { line ->
            array.put(
                JSONObject()
                    .put("t", line.text)
                    .put("x", line.box.left * sx)
                    .put("y", line.box.top * sy)
                    .put("w", line.box.width() * sx)
                    .put("h", line.box.height() * sy)
                    .put("s", line.box.height().toDouble() * sy * 0.8)
                    .put("k", 0)
            )
        }
        root.put("lines", array)
        root.put("blocks", JSONArray())
        return root.toString()
    }

    /**
     * P0-03: encodes a HYBRID page whose reading content is the native text
     * PLUS OCR text recognized from embedded images (C# twin: EncodeHybrid).
     * The native layout's lines and blocks are kept; the image-only OCR
     * lines are appended (scaled from bitmap pixels to PDF points) and
     * grouped into paragraph blocks — so the reader's reading blocks contain
     * ALL recognized content. Without this, the reader preferred the
     * native-only blocks and the merged OCR content was stored but never
     * shown.
     */
    fun encodeHybrid(
        layout: TextLayoutEngine.PageLayout,
        imageOnlyLines: List<OcrLine>,
        bitmapWidth: Int,
        bitmapHeight: Int,
        pageWidth: Double,
        pageHeight: Double
    ): String {
        val sx = if (bitmapWidth > 0) pageWidth / bitmapWidth else 1.0
        val sy = if (bitmapHeight > 0) pageHeight / bitmapHeight else 1.0
        val root = JSONObject()
        root.put("v", 2)
        root.put("pw", pageWidth)
        root.put("ph", pageHeight)

        val linesArray = JSONArray()
        layout.lines.forEach { line ->
            linesArray.put(
                JSONObject()
                    .put("t", line.text)
                    .put("x", line.x)
                    .put("y", line.top)
                    .put("w", line.width)
                    .put("h", line.height)
                    .put("s", line.fontSize)
                    .put("k", line.kind.ordinal)
            )
        }
        val extra = mutableListOf<LayoutLine>()
        imageOnlyLines.filter { it.text.isNotBlank() }.forEach { o ->
            val line = LayoutLine(
                text = o.text.trim(),
                x = o.box.left * sx,
                top = o.box.top * sy,
                width = o.box.width() * sx,
                height = o.box.height() * sy,
                fontSize = o.box.height().toDouble() * sy * 0.8,
                kind = LineKind.BODY
            )
            extra.add(line)
            linesArray.put(
                JSONObject()
                    .put("t", line.text)
                    .put("x", line.x)
                    .put("y", line.top)
                    .put("w", line.width)
                    .put("h", line.height)
                    .put("s", line.fontSize)
                    .put("k", line.kind.ordinal)
            )
        }
        root.put("lines", linesArray)

        val blocksArray = JSONArray()
        layout.blocks.forEach { block ->
            blocksArray.put(
                JSONObject()
                    .put("k", block.kind.ordinal)
                    .put("t", block.text)
                    .put("fl", block.firstLineIndex)
            )
        }
        if (extra.isNotEmpty()) {
            // group vertically adjacent image-only lines into paragraph blocks
            val sorted = extra.sortedBy { it.top }
            val heights = sorted.map { it.height }.sorted()
            val medianHeight = heights[heights.size / 2]
            var group = mutableListOf<LayoutLine>()
            var groupStart = 0
            fun flushGroup() {
                if (group.isEmpty()) return
                val text = group.joinToString(" ") { it.text.trim() }
                if (text.isNotBlank()) {
                    blocksArray.put(
                        JSONObject()
                            .put("k", BlockKind.PARAGRAPH.ordinal)
                            .put("t", text)
                            .put("fl", layout.lines.size + groupStart)
                    )
                }
                group = mutableListOf()
            }
            for (i in sorted.indices) {
                if (group.isNotEmpty() && sorted[i].top - group.last().top > medianHeight * 1.7) {
                    flushGroup()
                    groupStart = i
                }
                group.add(sorted[i])
            }
            flushGroup()
        }
        root.put("blocks", blocksArray)
        return root.toString()
    }

    data class Parsed(
        val pageWidth: Double,
        val pageHeight: Double,
        val lines: List<PageLineBox>,
        val blocks: List<PageBlock>
    )

    /** Reads v2 object rows AND legacy v1 arrays (OCR pixels: lines only). */
    fun parse(json: String?): Parsed? {
        if (json.isNullOrBlank()) return null
        return try {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) parseLegacyArray(trimmed)
            else parseV2(trimmed)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseV2(json: String): Parsed {
        val root = JSONObject(json)
        val lines = mutableListOf<PageLineBox>()
        val array = root.optJSONArray("lines") ?: JSONArray()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            lines.add(
                PageLineBox(
                    text = o.optString("t", ""),
                    x = o.optDouble("x", 0.0),
                    top = o.optDouble("y", 0.0),
                    width = o.optDouble("w", 0.0),
                    height = o.optDouble("h", 0.0),
                    fontSize = o.optDouble("s", 12.0),
                    kind = LineKind.entries.getOrElse(o.optInt("k", 0)) { LineKind.BODY }
                )
            )
        }
        val blocks = mutableListOf<PageBlock>()
        val blockArray = root.optJSONArray("blocks") ?: JSONArray()
        for (i in 0 until blockArray.length()) {
            val o = blockArray.getJSONObject(i)
            blocks.add(
                PageBlock(
                    kind = BlockKind.entries.getOrElse(o.optInt("k", 0)) { BlockKind.PARAGRAPH },
                    text = o.optString("t", "")
                )
            )
        }
        return Parsed(root.optDouble("pw", 595.0), root.optDouble("ph", 842.0), lines, blocks)
    }

    private fun parseLegacyArray(json: String): Parsed {
        val array = JSONArray(json)
        val lines = mutableListOf<PageLineBox>()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            lines.add(
                PageLineBox(
                    text = o.optString("t", ""),
                    x = o.optDouble("x", 0.0),
                    top = o.optDouble("y", 0.0),
                    width = o.optDouble("w", 0.0),
                    height = o.optDouble("h", 0.0),
                    fontSize = o.optDouble("h", 12.0),
                    kind = LineKind.BODY
                )
            )
        }
        // Legacy rows are OCR pixel boxes; the consumer knows the bitmap size.
        return Parsed(0.0, 0.0, lines, emptyList())
    }
}
