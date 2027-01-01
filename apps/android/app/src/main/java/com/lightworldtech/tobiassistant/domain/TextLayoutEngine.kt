package com.lightworldtech.tobiassistant.domain

/**
 * Layout-aware text reconstruction (TA-001A §1) — Kotlin twin of
 * core/dotnet/TobiAssistant.Core/TextLayoutEngine.cs. Identical pipeline and
 * thresholds; both are unit-tested with the same cases so Android and Windows
 * reconstruct documents identically:
 *
 * atoms -> rows (baseline clustering) -> gutter detection -> row fragments
 * (columns) -> words (adaptive gap analysis) -> paragraphs/headings/list items.
 * Raw text (line-faithful) is preserved separately from reading text.
 */
/**
 * Line kind on the reconstructed page (C# twin: LineKind).
 */
enum class LineKind { BODY, HEADING, LIST_ITEM, PAGE_NUMBER }

/**
 * Block kind (C# twin: BlockKind).
 */
enum class BlockKind { PARAGRAPH, HEADING, LIST_ITEM, PAGE_NUMBER }

/**
 * One reconstructed line box on the page.
 */
data class LayoutLine(
    val text: String,
    val x: Double,
    val top: Double,
    val width: Double,
    val height: Double,
    val fontSize: Double,
    val kind: LineKind
)

/**
 * One reconstructed block (paragraph/heading/list item).
 */
data class LayoutBlock(val kind: BlockKind, val text: String, val firstLineIndex: Int)

/** One text fragment (usually one glyph) with its pen-advance interval and
 * top-down baseline — C# twin: TextAtom. */
data class TextAtom(
    val text: String,
    val x: Double,
    val endX: Double,
    val baseline: Double,
    val fontSize: Double,
    val fontName: String?
)

object TextLayoutEngine {

    data class TextRow(val baseline: Double, val atoms: List<TextAtom>)

    data class PageLayout(val rawText: String, val lines: List<LayoutLine>, val blocks: List<LayoutBlock>) {
        /** Reading text: blocks joined by blank lines; page numbers excluded
         * (the reader supplies its own page markers). */
        val readingText: String
            get() = blocks.filter { it.kind != BlockKind.PAGE_NUMBER }
                .joinToString("\n\n") { it.text }
    }

    fun analyze(atoms: List<TextAtom>, pageWidth: Double, pageHeight: Double): PageLayout {
        if (atoms.isEmpty()) return PageLayout("", emptyList(), emptyList())

        val fontSize = medianFontSize(atoms)
        val rows = buildRows(atoms, fontSize)
        val orderedFragments = orderFragmentsForReading(rows, pageWidth)

        val lines = mutableListOf<LayoutLine>()
        for (fragment in orderedFragments) {
            val text = buildLineText(fragment)
            if (text.isBlank()) continue
            val x = fragment.first().x
            val endX = fragment.last().endX
            val size = fragment.maxOf { it.fontSize }
            lines.add(
                LayoutLine(
                    text, x, maxOf(0.0, fragment.first().baseline - size * 0.8),
                    maxOf(0.0, endX - x), size * 1.15, size, LineKind.BODY
                )
            )
        }

        val bodySize = bodyFontSize(lines)
        val spacing = medianLineSpacing(lines)
        val blocks = buildBlocks(lines, bodySize, spacing, pageHeight)

        val raw = StringBuilder()
        for (line in lines) {
            if (line.kind == LineKind.PAGE_NUMBER) continue
            if (raw.isNotEmpty()) raw.append('\n')
            raw.append(line.text)
        }
        return PageLayout(raw.toString(), lines, blocks)
    }

    // ------------------------------------------------------------------ rows

    fun buildRows(atoms: List<TextAtom>, fontSize: Double): List<TextRow> {
        val tolerance = maxOf(1.5, fontSize * 0.55)
        val clusters = mutableListOf<MutableList<TextAtom>>()
        for (atom in atoms.sortedWith(compareBy({ it.baseline }, { it.x }))) {
            var placed = false
            for (i in clusters.indices.reversed()) {
                val median = median(clusters[i].map { it.baseline })
                val delta = atom.baseline - median
                if (kotlin.math.abs(delta) <= tolerance) {
                    clusters[i].add(atom)
                    placed = true
                    break
                }
                if (delta > tolerance * 4) break
            }
            if (!placed) clusters.add(mutableListOf(atom))
        }
        return clusters
            .map { cluster ->
                val ordered = cluster.sortedBy { it.x }
                TextRow(median(ordered.map { it.baseline }), ordered)
            }
            .sortedBy { it.baseline }
    }

    // ---------------------------------------------------------------- columns

    internal class Gutter(val start: Double, val end: Double) {
        val width get() = end - start
    }

    /** Vertical gutters from WITHIN-ROW gaps (see the C# twin for rationale). */
    internal fun findGutters(rows: List<TextRow>, pageWidth: Double): List<Gutter> {
        val minWidth = maxOf(18.0, pageWidth * 0.045)
        val rawGaps = mutableListOf<Pair<Double, Double>>()
        for (row in rows) {
            for (i in 1 until row.atoms.size) {
                val gap = row.atoms[i].x - row.atoms[i - 1].endX
                if (gap >= minWidth) rawGaps.add(row.atoms[i - 1].endX to row.atoms[i].x)
            }
        }

        val ordered = rawGaps.sortedBy { it.first }
        val clusters = mutableListOf<MutableList<Pair<Double, Double>>>()
        for (gap in ordered) {
            if (clusters.isNotEmpty() && gap.first <= clusters.last().last().second + 1.0) {
                clusters.last().add(gap)
            } else {
                clusters.add(mutableListOf(gap))
            }
        }

        val minSupport = maxOf(3.0, rows.size * 0.3)
        return clusters
            .filter { it.size >= minSupport }
            .map { cluster -> Gutter(cluster.maxOf { it.first }, cluster.minOf { it.second }) }
            .filter { it.width >= maxOf(6.0, pageWidth * 0.02) }
            .filter { it.start >= pageWidth * 0.06 && it.end <= pageWidth * 0.94 }
            .filter { it.width <= pageWidth * 0.45 }
            .sortedByDescending { it.width }
            .take(2)
            .sortedBy { it.start }
    }

    internal fun orderFragmentsForReading(rows: List<TextRow>, pageWidth: Double): List<List<TextAtom>> {
        val gutters = findGutters(rows, pageWidth)
        if (gutters.isEmpty() || rows.size < 6) return rows.map { it.atoms }

        val fragmentsPerRow = mutableListOf<List<List<TextAtom>>>()
        val crossers = mutableSetOf<TextRow>()
        for (row in rows) {
            if (row.atoms.any { a -> gutters.any { g -> a.x < g.end && a.endX > g.start } }) {
                crossers.add(row)
                fragmentsPerRow.add(listOf(row.atoms))
                continue
            }
            val pieces = mutableListOf(mutableListOf<TextAtom>())
            for (i in row.atoms.indices) {
                if (pieces.last().isNotEmpty()) {
                    val previous = row.atoms[i - 1]
                    val next = row.atoms[i]
                    val straddles = gutters.any { g ->
                        previous.endX <= g.start + 0.5 && next.x >= g.end - 0.5
                    }
                    if (straddles) pieces.add(mutableListOf())
                }
                pieces.last().add(row.atoms[i])
            }
            fragmentsPerRow.add(pieces)
        }

        // candidate bands between gutters
        val bounds = mutableListOf(0.0 to Double.MAX_VALUE)
        for (gutter in gutters) {
            for (i in bounds.indices) {
                if (gutter.start > bounds[i].first && gutter.end < bounds[i].second) {
                    val oldEnd = bounds[i].second
                    bounds[i] = bounds[i].first to gutter.start
                    bounds.add(i + 1, gutter.end to oldEnd)
                    break
                }
            }
        }

        val bandFragments = mutableMapOf<Int, MutableList<List<TextAtom>>>()
        for (pieces in fragmentsPerRow) {
            for (piece in pieces) {
                if (piece.isEmpty()) continue
                for (i in bounds.indices) {
                    val inBand = if (bounds[i].second == Double.MAX_VALUE) {
                        piece.first().x >= bounds[i].first - 1
                    } else {
                        piece.first().x >= bounds[i].first - 1 && piece.last().endX <= bounds[i].second + 1
                    }
                    if (inBand) {
                        bandFragments.getOrPut(i) { mutableListOf() }.add(piece)
                        break
                    }
                }
            }
        }

        val columnBands = mutableListOf<Int>()
        for ((band, fragments) in bandFragments) {
            if (fragments.size < 4) continue
            val avgChars = fragments.map { f -> f.sumOf { it.text.length } }.average()
            if (avgChars < 25.0) continue // tabular: keep row-major order
            columnBands.add(band)
        }
        if (columnBands.size < 2) return rows.map { it.atoms }

        val ordered = mutableListOf<List<TextAtom>>()
        var index = 0
        while (index < rows.size) {
            val row = rows[index]
            if (row in crossers) {
                ordered.addAll(fragmentsPerRow[index])
                index++
                continue
            }
            val bandRows = mutableListOf<Int>()
            while (index < rows.size && rows[index] !in crossers) {
                bandRows.add(index)
                index++
            }
            for (band in columnBands.sortedBy { bounds[it].first }) {
                val start = bounds[band].first
                val end = bounds[band].second
                for (rowIndex in bandRows) {
                    for (piece in fragmentsPerRow[rowIndex]) {
                        if (piece.isEmpty()) continue
                        val inBand = if (end == Double.MAX_VALUE) {
                            piece.first().x >= start - 1
                        } else {
                            piece.first().x >= start - 1 && piece.last().endX <= end + 1
                        }
                        if (inBand) ordered.add(piece)
                    }
                }
            }
        }
        return ordered
    }

    // ------------------------------------------------------------------ words

    /** Adaptive word-boundary reconstruction (see the C# twin for rationale). */
    fun buildLineText(atoms: List<TextAtom>): String {
        val gaps = mutableListOf<Double>()
        for (i in 0 until atoms.size - 1) {
            val g = atoms[i + 1].x - atoms[i].endX
            if (g <= 0) continue
            val threshold = maxOf(0.6, 0.16 * maxOf(atoms[i].fontSize, atoms[i + 1].fontSize))
            gaps.add(g / threshold)
        }
        val ratio = adaptiveSpaceRatio(gaps)

        val sb = StringBuilder()
        var pendingSpace = false
        for (i in atoms.indices) {
            val atom = atoms[i]
            val leading = atom.text.isNotEmpty() && atom.text[0].isWhitespace()
            val trailing = atom.text.isNotEmpty() && atom.text.last().isWhitespace()
            val core = atom.text.trim()
            if (core.isEmpty()) {
                pendingSpace = true
                continue
            }
            if (sb.isNotEmpty() && (pendingSpace || leading)) sb.append(' ')
            sb.append(core)
            pendingSpace = trailing

            if (i < atoms.size - 1) {
                val g = atoms[i + 1].x - atom.endX
                val threshold = maxOf(0.6, 0.16 * maxOf(atom.fontSize, atoms[i + 1].fontSize))
                if (g > 0 && g / threshold > ratio) pendingSpace = true
            }
        }
        return sb.toString().trim()
    }

    fun adaptiveSpaceRatio(ratios: List<Double>): Double {
        val valid = ratios.filter { it in 0.2..6.0 }.sorted()
        if (valid.size < 4) return 1.0
        var bestJump = 0.0
        var bestMid = 1.0
        for (i in 1 until valid.size) {
            val lower = valid[i - 1]
            val upper = valid[i]
            if (lower < 0.25) continue
            val jump = upper / maxOf(lower, 0.05)
            if (jump > bestJump && lower >= 0.4 && upper <= 3.0 && i >= 2 && valid.size - i >= 2) {
                bestJump = jump
                bestMid = kotlin.math.sqrt(lower * upper)
            }
        }
        return if (bestJump >= 1.6) bestMid else 1.0
    }

    // ---------------------------------------------------------------- blocks

    internal fun buildBlocks(
        orderedLines: List<LayoutLine>,
        bodySize: Double,
        spacing: Double,
        pageHeight: Double
    ): List<LayoutBlock> {
        val blocks = mutableListOf<LayoutBlock>()
        var paragraph = mutableListOf<LayoutLine>()
        val flowLeft = if (orderedLines.isEmpty()) 0.0 else orderedLines.minOf { it.x }
        // Adaptive paragraph detection: a line starts a new paragraph when
        // the vertical gap JUMPS relative to the previous line-to-line gap,
        // when it is first-line indented, or when the font size signals a
        // heading (see the C# twin for rationale).
        var previousGap: Double? = null

        fun flush() {
            if (paragraph.isEmpty()) return
            val text = joinParagraphLines(paragraph)
            if (text.isNotBlank()) {
                val kind = classifyBlock(paragraph, text, bodySize, pageHeight)
                blocks.add(LayoutBlock(kind, text, orderedLines.indexOf(paragraph.first())))
            }
            paragraph = mutableListOf()
        }

        var previous: LayoutLine? = null
        for (line in orderedLines) {
            if (isPageNumber(line, pageHeight)) {
                flush()
                blocks.add(LayoutBlock(BlockKind.PAGE_NUMBER, line.text, orderedLines.indexOf(line)))
                previous = line
                previousGap = null
                continue
            }
            val prev = previous
            if (prev != null && prev.kind != LineKind.PAGE_NUMBER) {
                val gap = line.top - prev.top
                val indent = line.x - flowLeft
                val previousIndent = prev.x - flowLeft
                val startsNew =
                    (previousGap != null && gap > previousGap!! * 1.4 && gap > bodySize * 1.2) ||
                        (indent > bodySize * 0.6 && previousIndent <= bodySize * 0.3) ||
                        isHeading(line, bodySize) != isHeading(prev, bodySize)
                if (startsNew) flush()
                previousGap = gap
            }
            paragraph.add(line)
            previous = line
        }
        flush()
        return blocks
    }

    fun joinParagraphLines(lines: List<LayoutLine>): String {
        val sb = StringBuilder()
        for (line in lines) {
            val text = line.text.trimEnd()
            when {
                sb.isEmpty() -> sb.append(text)
                text.isNotEmpty() && sb.last() == '-' && text[0] in 'a'..'z' -> {
                    sb.setLength(sb.length - 1)
                    sb.append(text)
                }
                else -> sb.append(' ').append(text)
            }
        }
        return sb.toString().trim()
    }

    private fun classifyBlock(
        lines: List<LayoutLine>,
        text: String,
        bodySize: Double,
        pageHeight: Double
    ): BlockKind {
        if (isPageNumber(lines.first(), pageHeight)) return BlockKind.PAGE_NUMBER
        if (isListItem(text)) return BlockKind.LIST_ITEM
        if (lines.any { isHeading(it, bodySize) } && text.length <= 400) return BlockKind.HEADING
        return BlockKind.PARAGRAPH
    }

    private fun isHeading(line: LayoutLine, bodySize: Double): Boolean =
        line.fontSize >= bodySize * 1.25 && line.text.trim().length <= 200

    internal fun isListItem(text: String): Boolean {
        val t = text.trimStart()
        if (t.isEmpty()) return false
        if (t[0] in "•-–▪·⁣") return true
        if (t.length >= 2 && t[0].isDigit() && (t[1] == '.' || t[1] == ')'))
            return t.length <= 6 || t[2] == ' '
        if (t.length >= 2 && t[0] in 'a'..'z' && (t[1] == '.' || t[1] == ')'))
            return t.length <= 6 || t[2] == ' '
        // parenthesized legal forms: "(a) …", "(1) …"
        if (t.length >= 3 && t[0] == '(' && (t[1].isDigit() || t[1] in 'a'..'z') && t[2] == ')')
            return t.length <= 7 || t[3] == ' '
        return false
    }

    private fun isPageNumber(line: LayoutLine, pageHeight: Double): Boolean {
        val t = line.text.trim()
        if (t.length !in 1..12) return false
        if (!t.all { it.isDigit() && it.code < 128 }) return false
        return line.top < pageHeight * 0.08 || line.top > pageHeight * 0.90
    }

    // ---------------------------------------------------------------- stats

    fun medianFontSize(atoms: List<TextAtom>): Double {
        val sizes = atoms.map { it.fontSize }.filter { it > 0 }.sorted()
        if (sizes.isEmpty()) return 12.0
        return sizes[sizes.size / 2]
    }

    internal fun bodyFontSize(lines: List<LayoutLine>): Double {
        val weighted = mutableListOf<Double>()
        for (line in lines) {
            repeat(minOf(line.text.length, 80)) { weighted.add(line.fontSize) }
        }
        if (weighted.isEmpty()) return 12.0
        val ordered = weighted.sorted()
        return ordered[ordered.size / 2]
    }

    internal fun medianLineSpacing(lines: List<LayoutLine>): Double {
        val deltas = mutableListOf<Double>()
        for (i in 1 until lines.size) {
            val d = lines[i].top - lines[i - 1].top
            if (d in 1.0..80.0) deltas.add(d)
        }
        if (deltas.isEmpty()) return 14.0
        val ordered = deltas.sorted()
        return ordered[ordered.size / 2]
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val ordered = values.sorted()
        return ordered[ordered.size / 2]
    }
}
