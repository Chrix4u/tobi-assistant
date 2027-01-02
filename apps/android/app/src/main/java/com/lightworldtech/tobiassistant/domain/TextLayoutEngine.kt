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

/** Enumeration marker styles recognized at line start (P0-01, C# twin: MarkerStyle). */
enum class MarkerStyle { BULLET, NUMBERED, MULTI_LEVEL, PAREN_LABEL, ALPHABETIC, ROMAN }

/**
 * A line-leading enumeration marker, parsed BEFORE paragraph grouping so
 * numbered clauses are never merged into the preceding paragraph:
 * "1.", "12.", "10(a)(i)", "2.1", "a.", "(a)", "(iii)" (C# twin: LineMarker).
 */
data class LineMarker(val token: String, val style: MarkerStyle)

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
        val blocks = buildBlocks(lines, bodySize, spacing, pageWidth, pageHeight)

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

    // ---------------------------------------------------------------- markers

    /** Abbreviation initials that must NEVER be treated as alphabetic clause
     * markers ("s. 5 (1)" is a citation, not clause "s." — C# twin). */
    private val excludedAlphaMarkers = hashSetOf("s", "no", "fig", "vs")

    /** Party role words for identification rows (C# twin: PartyRoles). */
    private val partyRoles = hashSetOf(
        "PLAINTIFF", "DEFENDANT", "RESPONDENT", "PETITIONER", "APPELLANT",
        "ACCUSED", "APPLICANT", "WITNESS", "EXHIBITOR", "GUARANTOR", "SURETY",
        "LESSOR", "LESSEE", "VENDOR", "PURCHASER", "INSOLVENT", "DECEASED",
        "INTERESTED PARTY", "JUDGMENT CREDITOR", "JUDGMENT DEBTOR"
    )

    /**
     * Parses an enumeration marker from the start of a line, or null when the
     * line does not start one. Twin rule set with the C# engine; every branch
     * requires a space (or end of line) after the marker (P0-01).
     */
    fun parseMarker(lineText: String): LineMarker? {
        if (lineText.isEmpty()) return null
        var start = 0
        while (start < lineText.length && start < 8 && lineText[start] == ' ') start++
        val t = lineText.substring(start)
        if (t.isEmpty()) return null

        // ---- bullets: "• ", "- " (a space or end must follow the glyph)
        if (t[0] == '\u2022' || t[0] == '-' || t[0] == '\u2013' || t[0] == '\u25AA' ||
            t[0] == '\u00B7' || t[0] == '\u2023' || t[0] == '\u2043'
        ) {
            return if (t.length == 1 || t[1] == ' ') LineMarker(t[0].toString(), MarkerStyle.BULLET) else null
        }

        // ---- parenthesized labels: "(a)", "(12)", "(iii)", "(1a)"
        if (t[0] == '(') {
            val close = t.indexOf(')')
            if (close in 2..5 && isSimpleLabel(t.substring(1, close)) &&
                followedBySpaceOrEnd(t, close + 1)
            ) return LineMarker(t.substring(0, close + 1), MarkerStyle.PAREN_LABEL)
            return null
        }

        // ---- numeric family: "1.", "12)", "2.1", "1.2.3", "10(a)(i)"
        val digits = countAsciiDigits(t, 0)
        if (digits in 1..4) {
            if (digits + 1 < t.length && (t[digits] == '.' || t[digits] == ')') &&
                t[digits + 1] == ' ' && clauseStartFollow(t, digits + 2)
            ) return LineMarker(t.substring(0, digits + 1), MarkerStyle.NUMBERED)
            if (digits + 1 == t.length && (t[digits] == '.' || t[digits] == ')'))
                return LineMarker(t, MarkerStyle.NUMBERED)

            if (digits + 2 < t.length && t[digits] == '.' && t[digits + 1].let { it in '0'..'9' }) {
                var levels = 1
                var i = digits
                while (i + 1 < t.length && t[i] == '.' && t[i + 1] in '0'..'9') {
                    levels++
                    i += 1 + countAsciiDigits(t, i + 1)
                }
                if (levels in 2..4 && followedBySpaceOrEnd(t, i) && clauseStartFollow(t, i))
                    return LineMarker(t.substring(0, i), MarkerStyle.MULTI_LEVEL)
            }

            if (digits + 1 < t.length && t[digits] == '(') {
                var end = digits
                var groups = 0
                while (end < t.length && t[end] == '(' && groups < 3) {
                    val close = t.indexOf(')', end)
                    if (close < 0 || close - end !in 2..5 || !isSimpleLabel(t.substring(end + 1, close))) break
                    groups++
                    end = close + 1
                }
                if (groups >= 1 && followedBySpaceOrEnd(t, end) && clauseStartFollow(t, end))
                    return LineMarker(t.substring(0, end), MarkerStyle.MULTI_LEVEL)
            }
            return null
        }

        // ---- alphabetic: "a.", "bb)" — 1..2 lowercase letters (roman
        // single/double letters pass through here too: "i.", "iv.")
        val letters = countAsciiLower(t, 0)
        if (letters in 1..2 && letters + 1 <= t.length && (t[letters] == '.' || t[letters] == ')')) {
            if (followedBySpaceOrEnd(t, letters + 1)) {
                val word = t.substring(0, letters)
                if (word !in excludedAlphaMarkers)
                    return LineMarker(t.substring(0, letters + 1), MarkerStyle.ALPHABETIC)
            }
        }

        // ---- roman numerals, 3..4 chars (1..2 are covered above): "iii.", "xiv)"
        val roman = countRomanChars(t)
        if (roman in 3..4 && roman < t.length && (t[roman] == '.' || t[roman] == ')') &&
            isValidRoman(t.substring(0, roman)) && followedBySpaceOrEnd(t, roman + 1)
        ) return LineMarker(t.substring(0, roman + 1), MarkerStyle.ROMAN)

        return null
    }

    private fun followedBySpaceOrEnd(t: String, index: Int): Boolean =
        index >= t.length || t[index] == ' ' || t[index] == '\t'

    /** Numbered clause text conventionally starts with a capital, a digit, an
     * opening bracket or a quote; "12.5 per cent" and "5(1) of the Act"
     * (wrapped citations) start lowercase and are rejected. */
    private fun clauseStartFollow(t: String, index: Int): Boolean {
        var i = index
        while (i < t.length && t[i] == ' ') i++
        if (i >= t.length) return true
        val c = t[i]
        return c in 'A'..'Z' || c in '0'..'9' || c == '(' || c == '"' || c == '\u201C' || c == '['
    }

    private fun countAsciiDigits(t: String, from: Int): Int {
        var n = 0
        var i = from
        while (i < t.length && t[i] in '0'..'9') { n++; i++ }
        return n
    }

    private fun countAsciiLower(t: String, from: Int): Int {
        var n = 0
        var i = from
        while (i < t.length && t[i] in 'a'..'z') { n++; i++ }
        return n
    }

    private fun countRomanChars(t: String): Int {
        var n = 0
        while (n < t.length && "ivxlcdmIVXLCDM".indexOf(t[n]) >= 0) n++
        return n
    }

    /** Letters/digits, 1..4 chars, letter case uniform — "(a)", "(12)",
     * "(iii)", "(1a)" (C# twin: IsSimpleLabel). */
    private fun isSimpleLabel(inner: String): Boolean {
        if (inner.length !in 1..4) return false
        var hasUpper = false
        var hasLower = false
        for (c in inner) {
            if (c in '0'..'9') continue
            if (c in 'a'..'z') hasLower = true
            else if (c in 'A'..'Z') hasUpper = true
            else return false
        }
        return !(hasUpper && hasLower)
    }

    /** Valid subtractive roman numeral, 1..4 symbols, one case. "iii" ✓,
     * "xiv" ✓, "mix" ✗, "ivx" ✗. 3-4 symbol numerals are outline
     * enumerators (i..lxxxix) — c/d/m sequences are words, not clauses. */
    private fun isValidRoman(s: String): Boolean {
        if (s.length !in 1..4) return false
        var lower = true
        var upper = true
        for (c in s) {
            if (c in 'a'..'z') upper = false
            else if (c in 'A'..'Z') lower = false
            else return false
        }
        if (!lower && !upper) return false
        if (s.length >= 3) {
            for (c in s.lowercase()) if (c != 'i' && c != 'v' && c != 'x' && c != 'l') return false
        }
        val values = IntArray(s.length) { i ->
            when (s[i].lowercaseChar()) {
                'i' -> 1; 'v' -> 5; 'x' -> 10; 'l' -> 50; 'c' -> 100; 'd' -> 500; else -> 1000
            }
        }
        var sum = 0
        var i = 0
        while (i < values.size) {
            val next = if (i + 1 < values.size) values[i + 1] else 0
            if (next > values[i]) {
                val v = values[i]
                val legalPair = (v == 1 && (next == 5 || next == 10)) ||
                    (v == 10 && (next == 50 || next == 100)) ||
                    (v == 50 && next == 500) || (v == 100 && next == 1000)
                if (!legalPair) return false
                if (i + 2 < values.size) return false // pair must end the numeral
                sum += next - v
                i++
            } else {
                sum += values[i]
            }
            i++
        }
        return sum > 0
    }

    // ---------------------------------------------------------------- blocks

    private enum class SpecialBlock { NONE, CENTERED, PARTY_ROW }

    /**
     * P0-01 block grouping. Decisions are made from PAGE GEOMETRY (marker
     * text, X alignment, centering, font size) first; the vertical-gap rule
     * is the LAST signal, not the primary one. Numbered clauses are
     * recognized BEFORE paragraph grouping, so they are never merged into a
     * preceding paragraph, and hanging-indent continuation lines stay inside
     * their clause instead of being split off as new paragraphs. Exact twin
     * of the C# BuildBlocks.
     */
    fun buildBlocks(
        orderedLines: List<LayoutLine>,
        bodySize: Double,
        spacing: Double,
        pageWidth: Double,
        pageHeight: Double
    ): List<LayoutBlock> {
        val blocks = mutableListOf<LayoutBlock>()
        var paragraph = mutableListOf<LayoutLine>()
        var openIsItem = false
        var openSpecial = SpecialBlock.NONE
        var openKind = BlockKind.PARAGRAPH
        var blockLeft = 0.0
        var openEndedSentence = false
        var previousGap: Double? = null

        fun flush() {
            if (paragraph.isEmpty()) return
            val text = joinParagraphLines(paragraph)
            if (text.isNotBlank()) {
                val kind = if (openIsItem) BlockKind.LIST_ITEM else openKind
                blocks.add(LayoutBlock(kind, text, orderedLines.indexOf(paragraph.first())))
            }
            paragraph = mutableListOf()
            openIsItem = false
            openSpecial = SpecialBlock.NONE
            openKind = BlockKind.PARAGRAPH
            openEndedSentence = false
        }

        fun startBlock(line: LayoutLine, isItem: Boolean, kind: BlockKind, special: SpecialBlock) {
            flush()
            paragraph.add(line)
            openIsItem = isItem
            openKind = kind
            openSpecial = special
            blockLeft = line.x
            openEndedSentence = endsSentence(line.text)
        }

        var previous: LayoutLine? = null
        for (line in orderedLines) {
            val gap = previous?.let { line.top - it.top }

            if (isPageNumber(line, pageHeight)) {
                flush()
                blocks.add(LayoutBlock(BlockKind.PAGE_NUMBER, line.text, orderedLines.indexOf(line)))
                previous = line
                previousGap = null
                continue
            }

            // ---- 1. numbered/alphabetic/roman clauses BEFORE grouping (P0-01)
            val marker = parseMarker(line.text)
            if (marker != null && markerStartAllowed(previous, openEndedSentence, openSpecial, openKind)) {
                startBlock(line, isItem = true, BlockKind.LIST_ITEM, SpecialBlock.NONE)
                previous = line
                previousGap = gap
                continue
            }

            // hanging-indent continuation of the OPEN clause: decided BEFORE
            // the centering heuristic — a wide continuation line can look
            // "centered" by coincidence, but a line at the clause's content
            // column is by definition a continuation, never a new block.
            val hangingContinuation = openIsItem && marker == null &&
                line.x >= blockLeft + bodySize * 0.25 &&
                line.x <= blockLeft + bodySize * 6.5

            // ---- 2. centered headings / document titles and party rows
            val centered = !hangingContinuation && isCenteredLine(line, pageWidth)
            val party = !centered && !hangingContinuation && isPartyRow(line.text)
            if (centered || party) {
                // consecutive TIGHTLY spaced centered lines form ONE title
                // block; a large vertical break (e.g. "BETWEEN" after the
                // court header) starts a new centered block
                if (centered && openSpecial == SpecialBlock.CENTERED && paragraph.isNotEmpty() &&
                    gap != null && gap <= bodySize * 3.5
                ) {
                    paragraph.add(line)
                    openEndedSentence = endsSentence(line.text)
                } else {
                    val kind = if (centered && looksLikeTitle(line, bodySize)) BlockKind.HEADING
                    else BlockKind.PARAGRAPH
                    startBlock(line, false, kind, if (centered) SpecialBlock.CENTERED else SpecialBlock.PARTY_ROW)
                }
                previous = line
                previousGap = gap
                continue
            }

            // ---- 3. an open centered/party block never absorbs body text
            if (paragraph.isNotEmpty() && openSpecial != SpecialBlock.NONE) {
                startBlock(line, false, freshKind(line, bodySize), SpecialBlock.NONE)
            } else if (paragraph.isEmpty()) {
                startBlock(line, false, freshKind(line, bodySize), SpecialBlock.NONE)
            } else {
                // ---- 4. continuation decision for the open block
                val prev = previous!!
                val sameLeft = kotlin.math.abs(line.x - prev.x) <= bodySize * 0.35
                val sizeChange = isHeadingSize(line, bodySize) != isHeadingSize(prev, bodySize)
                val firstLineIndent = line.x > prev.x + bodySize * 0.5
                val gapJump = gap != null && previousGap != null &&
                    gap > previousGap!! * 1.4 && gap > bodySize * 1.2

                if (sizeChange) {
                    startBlock(line, false, freshKind(line, bodySize), SpecialBlock.NONE)
                } else if (firstLineIndent && !hangingContinuation) {
                    startBlock(line, false, BlockKind.PARAGRAPH, SpecialBlock.NONE)
                } else if (gapJump && !hangingContinuation) {
                    startBlock(line, false, BlockKind.PARAGRAPH, SpecialBlock.NONE)
                } else {
                    paragraph.add(line)
                    openEndedSentence = endsSentence(line.text)
                }
            }

            previous = line
            previousGap = gap
        }
        flush()
        return blocks
    }

    /** Kind for a block that starts on this line: oversized font or a short
     * predominantly-uppercase line ("AFFIDAVIT OF KOFI MENSAH") is a heading
     * (C# twin: FreshKind). */
    private fun freshKind(line: LayoutLine, bodySize: Double): BlockKind =
        if (isHeadingSize(line, bodySize) || (isMostlyUpper(line.text) && line.text.trim().length <= 80))
            BlockKind.HEADING else BlockKind.PARAGRAPH

    /** A marker line starts a new clause only when the previous line
     * plausibly ENDS something: a sentence/clause, a heading or title (which
     * carry no trailing punctuation), a party row, or another clause (inside
     * a numbered region the next number is almost surely a new clause, even
     * when the previous clause wrapped mid-sentence). Wrapped citations like
     * "…under section / 5(1) of the Act" or "12.5 per cent" stay
     * continuations: their lowercase follow-up fails the marker grammar
     * before this guard is even consulted (P0-01). */
    private fun markerStartAllowed(
        previous: LayoutLine?,
        openEndedSentence: Boolean,
        openSpecial: SpecialBlock,
        openKind: BlockKind
    ): Boolean {
        if (previous == null || previous.kind == LineKind.PAGE_NUMBER) return true
        return openEndedSentence || openSpecial != SpecialBlock.NONE ||
            openKind == BlockKind.HEADING || openKind == BlockKind.LIST_ITEM
    }

    /** Line text ends a sentence/clause (., :, ;, !, ?, ), quotes). */
    private fun endsSentence(text: String): Boolean {
        val t = text.trimEnd()
        if (t.isEmpty()) return false
        return when (t.last()) {
            '.', ':', ';', '!', '?', ')', '"', '\u201D' -> true
            else -> false
        }
    }

    /** Geometric centering: left and right margins roughly equal and the
     * line does not span the page (P0-01 alignment rule). */
    fun isCenteredLine(line: LayoutLine, pageWidth: Double): Boolean {
        if (pageWidth <= 0.0 || line.width <= 0.0) return false
        if (line.width > pageWidth * 0.8) return false
        val leftMargin = line.x
        val rightMargin = pageWidth - (line.x + line.width)
        return kotlin.math.abs(leftMargin - rightMargin) <= maxOf(6.0, pageWidth * 0.025)
    }

    /** Centered line that reads as a title/heading: larger than body or
     * predominantly uppercase ("IN THE HIGH COURT OF GHANA"). */
    private fun looksLikeTitle(line: LayoutLine, bodySize: Double): Boolean =
        line.fontSize >= bodySize * 1.05 || isMostlyUpper(line.text)

    private fun isMostlyUpper(text: String): Boolean {
        var letters = 0
        var upper = 0
        for (c in text) {
            if (!c.isLetter()) continue
            letters++
            if (c.isUpperCase()) upper++
        }
        return letters >= 4 && upper * 10 >= letters * 7
    }

    /** Party identification rows (P0-01): "PLAINTIFF: Kofi Mensah" or
     * "KOFI MENSAH                PLAINTIFF". Never merged into body. */
    fun isPartyRow(text: String): Boolean {
        val t = text.trim()
        if (t.length !in 3..90) return false
        val colon = t.indexOf(':')
        if (colon in 3..32 && isAllUpperLetters(t.substring(0, colon))) return true
        val lastSpace = t.lastIndexOf(' ')
        if (lastSpace >= 2) {
            if (t.substring(lastSpace + 1) in partyRoles) return true
            val secondLast = t.lastIndexOf(' ', lastSpace - 1)
            if (secondLast >= 0 && t.substring(secondLast + 1) in partyRoles) return true
        }
        return false
    }

    private fun isAllUpperLetters(t: String): Boolean {
        if (t.isEmpty()) return false
        for (c in t) {
            if (c.isLetter() && !c.isUpperCase()) return false
            if (!c.isLetter() && c != ' ' && c != '&' && c != '.' && c != '\'' && c != '-' && c != '/') return false
        }
        return true
    }

    /**
     * P0-01 CONSERVATIVE hyphenation: a line ending in "-" joins the next
     * line WITHOUT inserting or removing any character — the hyphen is always
     * preserved exactly as the document shows it. A hyphen preceded by a
     * space is a dash (joins with a space); a hyphen glued to a word is a
     * compound/identifier ("GH-SC", "inter-pretation") and joins with no
     * space. Genuine hyphens and identifiers are never rewritten.
     */
    fun joinParagraphLines(lines: List<LayoutLine>): String {
        val sb = StringBuilder()
        for (line in lines) {
            val text = line.text.trimEnd()
            when {
                sb.isEmpty() -> sb.append(text)
                sb.last() == '-' && text.isNotEmpty() -> {
                    if (sb.length >= 2 && sb[sb.length - 2] == ' ') sb.append(' ')
                    sb.append(text)
                }
                else -> sb.append(' ').append(text)
            }
        }
        return sb.toString().trim()
    }

    /** Size-based heading signal (font size well above body). */
    private fun isHeadingSize(line: LayoutLine, bodySize: Double): Boolean =
        line.fontSize >= bodySize * 1.25 && line.text.trim().length <= 200

    /** Backwards-compatible alias: a line/block starting an enumeration
     * marker is a list item (P0-01 marker grammar). */
    fun isListItem(text: String): Boolean = parseMarker(text) != null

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
