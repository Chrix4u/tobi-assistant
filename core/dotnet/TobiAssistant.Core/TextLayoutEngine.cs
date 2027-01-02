using System.Text;

namespace TobiAssistant.Core;

/// <summary>One text fragment (usually one glyph, sometimes a ligature like "fi")
/// with its geometric box. X/EndX are the PEN advance interval (not the ink
/// box), Baselines are TOP-DOWN, so the engine is identical for PdfPig
/// (y-up) and PDFBox (y-down) adapters.</summary>
public sealed record TextAtom(string Text, double X, double EndX, double Baseline, double FontSize, string? FontName);

/// <summary>One visually contiguous run of same-baseline atoms — a row fragment
/// after column splitting, i.e. the final "line".</summary>
public sealed record TextRow(double Baseline, List<TextAtom> Atoms);

public enum LineKind : byte { Body = 0, Heading = 1, ListItem = 2, PageNumber = 3 }

public sealed record LayoutLine(string Text, double X, double Top, double Width, double Height, double FontSize, LineKind Kind);

public enum BlockKind : byte { Paragraph = 0, Heading = 1, ListItem = 2, PageNumber = 3 }

/// <summary>One reconstructed block (paragraph/heading/list item) and the
/// first layout line it was built from.</summary>
public sealed record LayoutBlock(BlockKind Kind, string Text, int FirstLineIndex);

/// <summary>Full layout reconstruction for one page (TA-001A §1).</summary>
public sealed record PageLayout(string RawText, List<LayoutLine> Lines, List<LayoutBlock> Blocks)
{
    /// <summary>Reading text: blocks joined by blank lines (paragraph breaks).
    /// Detected page numbers are excluded — the reader supplies its own page
    /// markers, so the original number would be spoken twice.</summary>
    public string ReadingText => Blocks.Count == 0
        ? string.Empty
        : string.Join("\n\n", Blocks.Where(b => b.Kind != BlockKind.PageNumber).Select(b => b.Text));
}

/// <summary>
/// Layout-aware text reconstruction (TA-001A §1) replacing the fixed
/// character-gap / vertical-threshold heuristics. Every threshold is ADAPTIVE:
/// it is derived from per-page statistics (median font size, observed gap
/// ratios, line spacing), so the same code reconstructs contracts, slide
/// decks, two-column journals and tables without per-document tuning.
///
/// Pipeline: atoms -> rows (baseline clustering) -> gutter detection ->
/// row fragments (columns) -> words (adaptive gap analysis) -> paragraphs,
/// headings, list items. Rows are split at column gutters BEFORE word
/// assembly, so two-column pages never merge or interleave. Raw text
/// (line-faithful) is preserved separately from reading text.
/// </summary>
public static class TextLayoutEngine
{
    public static PageLayout Analyze(IReadOnlyList<TextAtom> atoms, double pageWidth, double pageHeight)
    {
        if (atoms.Count == 0) return new PageLayout(string.Empty, new List<LayoutLine>(), new List<LayoutBlock>());

        var fontSize = MedianFontSize(atoms);

        // 1. cluster same-baseline atoms into rows
        var rows = BuildRows(atoms, fontSize);

        // 2. columns: gutters, fragment split, reading order
        var orderedFragments = OrderFragmentsForReading(rows, pageWidth);

        // 3. word assembly per fragment
        var lines = new List<LayoutLine>();
        foreach (var fragment in orderedFragments)
        {
            var text = BuildLineText(fragment);
            if (string.IsNullOrWhiteSpace(text)) continue;
            var x = fragment[0].X;
            var endX = fragment[^1].EndX;
            var size = MaxFontSize(fragment);
            lines.Add(new LayoutLine(
                text, x, Math.Max(0, fragment[0].Baseline - size * 0.8),
                Math.Max(0, endX - x), size * 1.15, size, LineKind.Body));
        }

        // 4. blocks: paragraphs, headings, list items, page numbers
        var bodySize = BodyFontSize(lines);
        var spacing = MedianLineSpacing(lines);
        var blocks = BuildBlocks(lines, bodySize, spacing, pageWidth, pageHeight);

        // 5. raw text: line-faithful
        var raw = new StringBuilder();
        foreach (var line in lines)
        {
            if (line.Kind == LineKind.PageNumber) continue; // reader supplies page markers
            if (raw.Length > 0) raw.Append('\n');
            raw.Append(line.Text);
        }

        return new PageLayout(raw.ToString(), lines, blocks);
    }

    // ------------------------------------------------------------------ rows

    /// <summary>Clusters atoms whose baselines are within an adaptive tolerance
    /// (half the median font size, at least 1.5pt) into rows.</summary>
    public static List<TextRow> BuildRows(IReadOnlyList<TextAtom> atoms, double fontSize)
    {
        var tolerance = Math.Max(1.5, fontSize * 0.55);
        var clusters = new List<List<TextAtom>>();
        foreach (var atom in atoms.OrderBy(a => a.Baseline).ThenBy(a => a.X))
        {
            var placed = false;
            for (var i = clusters.Count - 1; i >= 0; i--)
            {
                var median = Median(clusters[i].Select(a => a.Baseline));
                var delta = atom.Baseline - median;
                if (Math.Abs(delta) <= tolerance)
                {
                    clusters[i].Add(atom);
                    placed = true;
                    break;
                }
                // clusters are baseline-ordered; far above means new cluster
                if (delta > tolerance * 4) break;
            }
            if (!placed) clusters.Add(new List<TextAtom> { atom });
        }

        var rows = new List<TextRow>();
        foreach (var cluster in clusters)
        {
            var ordered = cluster.OrderBy(a => a.X).ToList();
            rows.Add(new TextRow(Median(ordered.Select(a => a.Baseline)), ordered));
        }
        return rows.OrderBy(r => r.Baseline).ToList();
    }

    // ---------------------------------------------------------------- columns

    internal sealed record Gutter(double Start, double End);

    /// <summary>Vertical gutters are found from WITHIN-ROW gaps: an x-interval
    /// that many rows jump across with a wide internal gap. Rows whose atoms
    /// continuously cross the interval (titles, rules) are full-width content.
    /// Detecting from row spans would find nothing, because a baseline row on
    /// a two-column page already spans both columns.</summary>
    internal static List<Gutter> FindGutters(List<TextRow> rows, double pageWidth)
    {
        var minWidth = Math.Max(18.0, pageWidth * 0.045);
        var rawGaps = new List<(double Start, double End)>();
        foreach (var row in rows)
        {
            for (var i = 1; i < row.Atoms.Count; i++)
            {
                var gap = row.Atoms[i].X - row.Atoms[i - 1].EndX;
                if (gap >= minWidth)
                    rawGaps.Add((row.Atoms[i - 1].EndX, row.Atoms[i].X));
            }
        }

        // cluster overlapping gaps; a cluster must be supported by many rows
        var ordered = rawGaps.OrderBy(g => g.Start).ToList();
        var clusters = new List<List<(double Start, double End)>>();
        foreach (var gap in ordered)
        {
            if (clusters.Count > 0 && gap.Start <= clusters[^1][^1].End + 1.0)
                clusters[^1].Add(gap);
            else
                clusters.Add(new List<(double Start, double End)> { gap });
        }

        var minSupport = Math.Max(3, rows.Count * 0.3);
        return clusters
            .Where(c => c.Count >= minSupport)
            // INTERSECTION of the supporting gaps: only the region every
            // gap actually jumps across is a gutter. (The hull would swallow
            // atoms of rows that end later than the earliest, turning whole
            // columns into false "crossers".)
            .Select(c => new Gutter(c.Max(g => g.Start), c.Min(g => g.End)))
            .Where(g => g.End - g.Start >= Math.Max(6.0, pageWidth * 0.02))
            .Where(g => g.Start >= pageWidth * 0.06 && g.End <= pageWidth * 0.94)
            .Where(g => g.End - g.Start <= pageWidth * 0.45)
            .OrderByDescending(g => g.End - g.Start)
            .Take(2)
            .OrderBy(g => g.Start)
            .ToList();
    }

    /// <summary>Rows split at gutters produce fragments; a row whose atoms
    /// straddle a gutter continuously is a full-width crosser.</summary>
    internal static List<List<TextAtom>> OrderFragmentsForReading(List<TextRow> rows, double pageWidth)
    {
        var gutters = FindGutters(rows, pageWidth);
        if (gutters.Count == 0 || rows.Count < 6)
            return rows.Select(r => r.Atoms).ToList();

        // split each row into fragments at gutters; detect crossers
        var fragmentsPerRow = new List<List<List<TextAtom>>>();
        var crossers = new HashSet<TextRow>();
        foreach (var row in rows)
        {
            if (row.Atoms.Any(a => gutters.Any(g => a.X < g.End && a.EndX > g.Start)))
            {
                crossers.Add(row);
                fragmentsPerRow.Add(new List<List<TextAtom>> { row.Atoms });
                continue;
            }
            var pieces = new List<List<TextAtom>> { new List<TextAtom>() };
            for (var i = 0; i < row.Atoms.Count; i++)
            {
                if (pieces[^1].Count > 0)
                {
                    var previous = row.Atoms[i - 1];
                    var next = row.Atoms[i];
                    var straddles = gutters.Any(g => previous.EndX <= g.Start + 0.5 && next.X >= g.End - 0.5);
                    if (straddles) pieces.Add(new List<TextAtom>());
                }
                pieces[^1].Add(row.Atoms[i]);
            }
            fragmentsPerRow.Add(pieces);
        }

        // candidate bands = gutter-delimited x-ranges with >= 4 fragments and
        // paragraph-width average content. Table cells are SHORT: any band
        // below the width bar cancels the split so tables stay row-major.
        var bounds = new List<(double Start, double End)> { (0, double.MaxValue) };
        foreach (var gutter in gutters)
        {
            for (var i = 0; i < bounds.Count; i++)
            {
                if (gutter.Start > bounds[i].Start && gutter.End < bounds[i].End)
                {
                    bounds.Insert(i + 1, (gutter.End, bounds[i].End));
                    bounds[i] = (bounds[i].Start, gutter.Start);
                    break;
                }
            }
        }

        var bandFragments = new Dictionary<int, List<List<TextAtom>>>();
        foreach (var pieces in fragmentsPerRow)
        {
            foreach (var piece in pieces)
            {
                if (piece.Count == 0) continue;
                for (var i = 0; i < bounds.Count; i++)
                {
                    var inBand = bounds[i].End == double.MaxValue
                        ? piece[0].X >= bounds[i].Start - 1
                        : piece[0].X >= bounds[i].Start - 1 && piece[^1].EndX <= bounds[i].End + 1;
                    if (inBand)
                    {
                        bandFragments.TryAdd(i, new List<List<TextAtom>>());
                        bandFragments[i].Add(piece);
                        break;
                    }
                }
            }
        }

        var columnBands = new List<int>();
        foreach (var band in bandFragments.Keys)
        {
            var fragments = bandFragments[band];
            if (fragments.Count < 4) continue;
            var avgChars = fragments.Average(f => f.Sum(a => a.Text.Length));
            if (avgChars < 25) continue; // tabular: keep row-major order
            columnBands.Add(band);
        }
        if (columnBands.Count < 2)
            return rows.Select(r => r.Atoms).ToList();

        // reading order: crossers in place; bands of column content between
        // them are emitted band by band (left to right, top to bottom).
        var ordered = new List<List<TextAtom>>();
        var index = 0;
        while (index < rows.Count)
        {
            var row = rows[index];
            if (crossers.Contains(row))
            {
                ordered.AddRange(fragmentsPerRow[index]);
                index++;
                continue;
            }
            var bandRows = new List<int>();
            while (index < rows.Count && !crossers.Contains(rows[index]))
            {
                bandRows.Add(index);
                index++;
            }
            foreach (var band in columnBands.OrderBy(b => bounds[b].Start))
            {
                var start = bounds[band].Start;
                var end = bounds[band].End;
                foreach (var rowIndex in bandRows)
                {
                    foreach (var piece in fragmentsPerRow[rowIndex])
                    {
                        if (piece.Count == 0) continue;
                        var inBand = end == double.MaxValue
                            ? piece[0].X >= start - 1
                            : piece[0].X >= start - 1 && piece[^1].EndX <= end + 1;
                        if (inBand) ordered.Add(piece);
                    }
                }
            }
        }
        return ordered;
    }

    // ------------------------------------------------------------------ words

    /// <summary>Adaptive word-boundary reconstruction: explicit space atoms are
    /// honoured, and implicit gaps are compared against a threshold derived
    /// from THIS line's gap distribution when it is clearly bimodal (word
    /// gaps vs kerning), falling back to 16% of the font size.</summary>
    public static string BuildLineText(List<TextAtom> atoms)
    {
        var gaps = new List<double>();
        for (var i = 0; i < atoms.Count - 1; i++)
        {
            var g = atoms[i + 1].X - atoms[i].EndX;
            if (g <= 0) continue;
            var threshold = Math.Max(0.6, 0.16 * Math.Max(atoms[i].FontSize, atoms[i + 1].FontSize));
            gaps.Add(g / threshold);
        }

        var ratio = AdaptiveSpaceRatio(gaps);

        var sb = new StringBuilder();
        var pendingSpace = false;
        for (var i = 0; i < atoms.Count; i++)
        {
            var atom = atoms[i];
            var text = atom.Text;

            // Explicit whitespace inside an atom is preserved as word breaks.
            var leading = text.Length > 0 && char.IsWhiteSpace(text[0]);
            var trailing = text.Length > 0 && char.IsWhiteSpace(text[^1]);
            var core = text.Trim();
            if (core.Length == 0)
            {
                pendingSpace = true;
                continue;
            }

            if (sb.Length > 0 && (pendingSpace || leading)) sb.Append(' ');
            sb.Append(core);
            pendingSpace = trailing;

            if (i < atoms.Count - 1)
            {
                var g = atoms[i + 1].X - atom.EndX;
                var threshold = Math.Max(0.6, 0.16 * Math.Max(atom.FontSize, atoms[i + 1].FontSize));
                if (g > 0 && g / threshold > ratio) pendingSpace = true;
            }
        }
        return sb.ToString().Trim();
    }

    /// <summary>1.0 = use the base threshold. When the positive gap ratios show a
    /// clean bimodal split (word gaps vs intra-word gaps), the midpoint of the
    /// largest jump becomes the threshold, adapted to THIS line.</summary>
    public static double AdaptiveSpaceRatio(List<double> ratios)
    {
        var valid = ratios.Where(r => r is > 0.2 and < 6.0).OrderBy(r => r).ToList();
        if (valid.Count < 4) return 1.0;
        var bestJump = 0.0;
        var bestMid = 1.0;
        for (var i = 1; i < valid.Count; i++)
        {
            var lower = valid[i - 1];
            var upper = valid[i];
            if (lower < 0.25) continue; // definitely intra-word kerning
            var jump = upper / Math.Max(lower, 0.05);
            if (jump > bestJump && lower >= 0.4 && upper <= 3.0 && i >= 2 && valid.Count - i >= 2)
            {
                bestJump = jump;
                bestMid = Math.Sqrt(lower * upper);
            }
        }
        return bestJump >= 1.6 ? bestMid : 1.0;
    }

    // ---------------------------------------------------------------- markers

    /// <summary>Enumeration marker styles recognized at line start (P0-01).</summary>
    public enum MarkerStyle : byte
    {
        Bullet, Numbered, MultiLevel, ParenLabel, Alphabetic, Roman
    }

    /// <summary>A line-leading enumeration marker, parsed BEFORE paragraph
    /// grouping so numbered clauses are never merged into the preceding
    /// paragraph: "1.", "12.", "10(a)(i)", "2.1", "a.", "(a)", "(iii)".</summary>
    public sealed record LineMarker(string Token, MarkerStyle Style);

    /// <summary>Abbreviation initials that must NEVER be treated as alphabetic
    /// clause markers ("s. 5 (1)" is a citation, not clause "s.").</summary>
    private static readonly HashSet<string> ExcludedAlphaMarkers = new(StringComparer.Ordinal)
    { "s", "no", "fig", "vs" };

    /// <summary>Parses an enumeration marker from the start of a line, or null
    /// when the line does not start one. Twin rule set with the Kotlin engine;
    /// every branch requires a space (or end of line) after the marker.</summary>
    public static LineMarker? ParseMarker(string lineText)
    {
        if (string.IsNullOrEmpty(lineText)) return null;
        // leading indentation is allowed (hanging-indent styles), max 8 spaces
        var start = 0;
        while (start < lineText.Length && start < 8 && lineText[start] == ' ') start++;
        var t = lineText[start..];
        if (t.Length == 0) return null;

        // ---- bullets: "• ", "- " (a space or end must follow the glyph)
        if (t[0] is '•' or '-' or '–' or '▪' or '·' or '\u25AA' or '\u2023' or '\u2043')
            return t.Length == 1 || t[1] == ' '
                ? new LineMarker(t[0].ToString(), MarkerStyle.Bullet)
                : null;

        // ---- parenthesized labels: "(a)", "(12)", "(iii)", "(1a)"
        if (t[0] == '(')
        {
            var close = t.IndexOf(')');
            if (close is >= 2 and <= 5 && IsSimpleLabel(t[1..close]) &&
                FollowedBySpaceOrEnd(t, close + 1))
                return new LineMarker(t[..(close + 1)], MarkerStyle.ParenLabel);
            return null;
        }

        // ---- numeric family: "1.", "12)", "2.1", "1.2.3", "10(a)(i)"
        var digits = CountAsciiDigits(t, 0);
        if (digits is >= 1 and <= 4)
        {
            // simple: "12." / "12)"
            if (digits + 1 < t.Length && (t[digits] == '.' || t[digits] == ')') &&
                t[digits + 1] == ' ' && ClauseStartFollow(t, digits + 2))
                return new LineMarker(t[..(digits + 1)], MarkerStyle.Numbered);
            if (digits + 1 == t.Length && (t[digits] == '.' || t[digits] == ')'))
                return new LineMarker(t, MarkerStyle.Numbered);

            // multi-level: "2.1", "1.2.3" — 2..4 numeric levels
            if (digits + 2 < t.Length && t[digits] == '.' && char.IsAsciiDigit(t[digits + 1]))
            {
                var levels = 1;
                var i = digits;
                while (i + 1 < t.Length && t[i] == '.' && char.IsAsciiDigit(t[i + 1]))
                {
                    levels++;
                    i += 1 + CountAsciiDigits(t, i + 1);
                }
                if (levels is >= 2 and <= 4 && FollowedBySpaceOrEnd(t, i) && ClauseStartFollow(t, i))
                    return new LineMarker(t[..i], MarkerStyle.MultiLevel);
            }

            // nested paren groups: "12(a)", "5(1)(i)" — 1..3 groups
            if (digits + 1 < t.Length && t[digits] == '(')
            {
                var end = digits;
                var groups = 0;
                while (end < t.Length && t[end] == '(' && groups < 3)
                {
                    var close = t.IndexOf(')', end);
                    if (close < 0 || close - end is < 2 or > 5 || !IsSimpleLabel(t[(end + 1)..close])) break;
                    groups++;
                    end = close + 1;
                }
                if (groups >= 1 && FollowedBySpaceOrEnd(t, end) && ClauseStartFollow(t, end))
                    return new LineMarker(t[..end], MarkerStyle.MultiLevel);
            }
            return null;
        }

        // ---- alphabetic: "a.", "bb)" — 1..2 lowercase letters (roman
        // single/double letters pass through here too: "i.", "iv.")
        var letters = CountAsciiLower(t, 0);
        if (letters is >= 1 and <= 2 && letters + 1 <= t.Length &&
            (t[letters] == '.' || t[letters] == ')'))
        {
            if (FollowedBySpaceOrEnd(t, letters + 1))
            {
                var word = t[..letters];
                if (!ExcludedAlphaMarkers.Contains(word))
                    return new LineMarker(t[..(letters + 1)], MarkerStyle.Alphabetic);
            }
        }

        // ---- roman numerals, 3..4 chars (1..2 are covered above): "iii.", "xiv)"
        var roman = CountRomanChars(t);
        if (roman is >= 3 and <= 4 && roman < t.Length && (t[roman] == '.' || t[roman] == ')') &&
            IsValidRoman(t[..roman]) && FollowedBySpaceOrEnd(t, roman + 1))
            return new LineMarker(t[..(roman + 1)], MarkerStyle.Roman);

        return null;
    }

    private static bool FollowedBySpaceOrEnd(string t, int index) =>
        index >= t.Length || t[index] == ' ' || t[index] == '\t';

    /// <summary>Numbered clause text conventionally starts with a capital, a
    /// digit, an opening bracket or a quote; "12.5 per cent" and "5(1) of the
    /// Act" (wrapped citations) start lowercase and are rejected.</summary>
    private static bool ClauseStartFollow(string t, int index)
    {
        while (index < t.Length && t[index] == ' ') index++;
        if (index >= t.Length) return true;
        var c = t[index];
        return char.IsAsciiLetterUpper(c) || char.IsAsciiDigit(c) ||
               c is '(' or '"' or '\u201C' or '[';
    }

    private static int CountAsciiDigits(string t, int from)
    {
        var n = 0;
        for (var i = from; i < t.Length && char.IsAsciiDigit(t[i]); i++) n++;
        return n;
    }

    private static int CountAsciiLower(string t, int from)
    {
        var n = 0;
        for (var i = from; i < t.Length && t[i] is >= 'a' and <= 'z'; i++) n++;
        return n;
    }

    private static int CountRomanChars(string t)
    {
        var n = 0;
        for (var i = 0; i < t.Length && "ivxlcdmIVXLCDM".IndexOf(t[i]) >= 0; i++) n++;
        return n;
    }

    /// <summary>Letters/digits, 1..4 chars, letter case uniform — "(a)", "(12)",
    /// "(iii)", "(1a)".</summary>
    private static bool IsSimpleLabel(string inner)
    {
        if (inner.Length is < 1 or > 4) return false;
        var hasUpper = false;
        var hasLower = false;
        foreach (var c in inner)
        {
            if (char.IsAsciiDigit(c)) continue;
            if (c is >= 'a' and <= 'z') hasLower = true;
            else if (c is >= 'A' and <= 'Z') hasUpper = true;
            else return false;
        }
        return !(hasUpper && hasLower);
    }

    /// <summary>Valid subtractive roman numeral, 1..4 symbols, one case.
    /// "iii" ✓, "xiv" ✓, "mix" ✗, "ivx" ✗. 3-4 symbol numerals are outline
    /// enumerators (i..lxxxix) — c/d/m sequences are words, not clauses.</summary>
    private static bool IsValidRoman(string s)
    {
        if (s.Length is < 1 or > 4) return false;
        var lower = true;
        var upper = true;
        foreach (var c in s)
        {
            if (c is >= 'a' and <= 'z') upper = false;
            else if (c is >= 'A' and <= 'Z') lower = false;
            else return false;
        }
        if (!lower && !upper) return false;
        if (s.Length >= 3)
        {
            // long enumerators use only i, v, x, l — "mix", "dim", "cid" die here
            foreach (var c in s.ToLowerInvariant())
                if (c is not ('i' or 'v' or 'x' or 'l')) return false;
        }
        var values = new int[s.Length];
        for (var i = 0; i < s.Length; i++)
        {
            values[i] = char.ToLowerInvariant(s[i]) switch
            {
                'i' => 1, 'v' => 5, 'x' => 10, 'l' => 50, 'c' => 100, 'd' => 500, _ => 1000
            };
        }
        var sum = 0;
        for (var i = 0; i < values.Length; i++)
        {
            var next = i + 1 < values.Length ? values[i + 1] : 0;
            if (next > values[i])
            {
                var v = values[i];
                if (!(v == 1 && (next == 5 || next == 10) ||
                      v == 10 && (next == 50 || next == 100) ||
                      v == 50 && next == 500 ||
                      v == 100 && next == 1000)) return false;
                if (i + 2 < values.Length) return false; // pair must end the numeral
                sum += next - v;
                i++;
            }
            else
            {
                sum += values[i];
            }
        }
        return sum > 0;
    }

    // ---------------------------------------------------------------- blocks

    private enum SpecialBlock : byte { None, Centered, PartyRow }

    /// <summary>
    /// P0-01 block grouping. Decisions are made from PAGE GEOMETRY (marker
    /// text, X alignment, centering, font size) first; the vertical-gap rule
    /// is the LAST signal, not the primary one. Numbered clauses are
    /// recognized BEFORE paragraph grouping, so they are never merged into a
    /// preceding paragraph, and hanging-indent continuation lines stay inside
    /// their clause instead of being split off as new paragraphs.
    /// </summary>
    public static List<LayoutBlock> BuildBlocks(
        List<LayoutLine> orderedLines, double bodySize, double spacing,
        double pageWidth, double pageHeight)
    {
        var blocks = new List<LayoutBlock>();
        var paragraph = new List<LayoutLine>();
        var openIsItem = false;               // block was started by a marker
        var openSpecial = SpecialBlock.None;  // centered / party-row block
        var openKind = BlockKind.Paragraph;   // kind decided when the block starts
        var blockLeft = 0.0;                  // X of the block's first line
        var openEndedSentence = false;        // last line of the open block ends a sentence
        double? previousGap = null;

        void Flush()
        {
            if (paragraph.Count == 0) return;
            var text = JoinParagraphLines(paragraph);
            if (!string.IsNullOrWhiteSpace(text))
            {
                var kind = openIsItem ? BlockKind.ListItem : openKind;
                blocks.Add(new LayoutBlock(kind, text, orderedLines.IndexOf(paragraph[0])));
            }
            paragraph = new List<LayoutLine>();
            openIsItem = false;
            openSpecial = SpecialBlock.None;
            openKind = BlockKind.Paragraph;
            openEndedSentence = false;
        }

        void StartBlock(LayoutLine line, bool isItem, BlockKind kind, SpecialBlock special)
        {
            Flush();
            paragraph.Add(line);
            openIsItem = isItem;
            openKind = kind;
            openSpecial = special;
            blockLeft = line.X;
            openEndedSentence = EndsSentence(line.Text);
        }

        LayoutLine? previous = null;
        foreach (var line in orderedLines)
        {
            var gap = previous != null ? line.Top - previous.Top : (double?)null;

            if (IsPageNumber(line, pageHeight))
            {
                Flush();
                blocks.Add(new LayoutBlock(BlockKind.PageNumber, line.Text, orderedLines.IndexOf(line)));
                previous = line;
                previousGap = null;
                continue;
            }

            // ---- 1. numbered/alphabetic/roman clauses BEFORE grouping (P0-01)
            var marker = ParseMarker(line.Text);
            if (marker != null && MarkerStartAllowed(previous, openEndedSentence, openSpecial, openKind))
            {
                StartBlock(line, isItem: true, BlockKind.ListItem, SpecialBlock.None);
                previous = line;
                previousGap = gap;
                continue;
            }

            // hanging-indent continuation of the OPEN clause: decided BEFORE
            // the centering heuristic — a wide continuation line can look
            // "centered" by coincidence, but a line at the clause's content
            // column is by definition a continuation, never a new block.
            var hangingContinuation = openIsItem && marker == null &&
                line.X >= blockLeft + bodySize * 0.25 &&
                line.X <= blockLeft + bodySize * 6.5;

            // ---- 2. centered headings / document titles and party rows
            var centered = !hangingContinuation && IsCenteredLine(line, pageWidth);
            var party = !centered && !hangingContinuation && IsPartyRow(line.Text);
            if (centered || party)
            {
                // consecutive TIGHTLY spaced centered lines form ONE title
                // block; a large vertical break (e.g. "BETWEEN" after the
                // court header) starts a new centered block
                if (centered && openSpecial == SpecialBlock.Centered && paragraph.Count > 0 &&
                    gap != null && gap <= bodySize * 3.5)
                {
                    paragraph.Add(line);
                    openEndedSentence = EndsSentence(line.Text);
                }
                else
                {
                    var kind = centered && LooksLikeTitle(line, bodySize)
                        ? BlockKind.Heading
                        : BlockKind.Paragraph;
                    StartBlock(line, isItem: false, kind,
                        centered ? SpecialBlock.Centered : SpecialBlock.PartyRow);
                }
                previous = line;
                previousGap = gap;
                continue;
            }

            // ---- 3. an open centered/party block never absorbs body text
            if (paragraph.Count > 0 && openSpecial != SpecialBlock.None)
                StartBlock(line, isItem: false, FreshKind(line, bodySize), SpecialBlock.None);
            else if (paragraph.Count == 0)
                StartBlock(line, isItem: false, FreshKind(line, bodySize), SpecialBlock.None);
            else
            {
                // ---- 4. continuation decision for the open block
                var sameLeft = previous != null && Math.Abs(line.X - previous.X) <= bodySize * 0.35;
                var sizeChange = IsHeadingSize(line, bodySize) != IsHeadingSize(previous!, bodySize);
                var firstLineIndent = previous != null && line.X > previous.X + bodySize * 0.5;
                var gapJump = gap != null && previousGap != null &&
                    gap > previousGap * 1.4 && gap > bodySize * 1.2;

                if (sizeChange)
                    StartBlock(line, isItem: false, FreshKind(line, bodySize), SpecialBlock.None);
                else if (firstLineIndent && !hangingContinuation)
                    StartBlock(line, isItem: false, BlockKind.Paragraph, SpecialBlock.None);
                else if (gapJump && !hangingContinuation)
                    StartBlock(line, isItem: false, BlockKind.Paragraph, SpecialBlock.None);
                else
                {
                    paragraph.Add(line);
                    openEndedSentence = EndsSentence(line.Text);
                }
            }

            previous = line;
            previousGap = gap;
        }
        Flush();
        return blocks;
    }

    /// <summary>Kind for a block that starts on this line: oversized font or a
    /// short predominantly-uppercase line ("AFFIDAVIT OF KOFI MENSAH") is a
    /// heading; everything else is a paragraph.</summary>
    private static BlockKind FreshKind(LayoutLine line, double bodySize) =>
        IsHeadingSize(line, bodySize) || IsMostlyUpper(line.Text) && line.Text.Trim().Length <= 80
            ? BlockKind.Heading
            : BlockKind.Paragraph;

    /// <summary>A marker line starts a new clause only when the previous line
    /// plausibly ENDS something: a sentence/clause, a heading or title (which
    /// carry no trailing punctuation), a party row, or another clause (inside
    /// a numbered region the next number is almost surely a new clause, even
    /// when the previous clause wrapped mid-sentence). Wrapped citations like
    /// "…under section / 5(1) of the Act" or "12.5 per cent" stay
    /// continuations: their lowercase follow-up fails the marker grammar
    /// before this guard is even consulted (P0-01).</summary>
    private static bool MarkerStartAllowed(
        LayoutLine? previous, bool openEndedSentence, SpecialBlock openSpecial, BlockKind openKind)
    {
        if (previous == null || previous.Kind == LineKind.PageNumber) return true;
        return openEndedSentence || openSpecial != SpecialBlock.None ||
               openKind == BlockKind.Heading || openKind == BlockKind.ListItem;
    }

    /// <summary>Line text ends a sentence/clause (., :, ;, !, ?, ), quotes) or
    /// a lone uppercase role — continuations after these may host markers.</summary>
    private static bool EndsSentence(string text)
    {
        var t = text.TrimEnd();
        if (t.Length == 0) return false;
        var last = t[^1];
        return last is '.' or ':' or ';' or '!' or '?' or ')' or '"' or '\u201D';
    }

    /// <summary>Geometric centering: left and right margins roughly equal and
    /// the line does not span the page (P0-01 alignment rule).</summary>
    internal static bool IsCenteredLine(LayoutLine line, double pageWidth)
    {
        if (pageWidth <= 0 || line.Width <= 0) return false;
        if (line.Width > pageWidth * 0.8) return false;
        var leftMargin = line.X;
        var rightMargin = pageWidth - (line.X + line.Width);
        return Math.Abs(leftMargin - rightMargin) <= Math.Max(6.0, pageWidth * 0.025);
    }

    /// <summary>Centered line that reads as a title/heading: larger than body
    /// or predominantly uppercase ("IN THE HIGH COURT OF GHANA").</summary>
    private static bool LooksLikeTitle(LayoutLine line, double bodySize) =>
        line.FontSize >= bodySize * 1.05 || IsMostlyUpper(line.Text);

    private static bool IsMostlyUpper(string text)
    {
        var letters = 0;
        var upper = 0;
        foreach (var c in text)
        {
            if (!char.IsLetter(c)) continue;
            letters++;
            if (char.IsUpper(c)) upper++;
        }
        return letters >= 4 && upper * 10 >= letters * 7;
    }

    /// <summary>Party identification rows (P0-01): "PLAINTIFF: Kofi Mensah"
    /// or "KOFI MENSAH                PLAINTIFF". Never merged into body.</summary>
    internal static bool IsPartyRow(string text)
    {
        var t = text.Trim();
        if (t.Length is < 3 or > 90) return false;
        // "LABEL: value" form
        var colon = t.IndexOf(':');
        if (colon is >= 3 and <= 32 && IsAllUpperLetters(t[..colon])) return true;
        // "Name  ROLE" form — ends with a party role word (or two words)
        var lastSpace = t.LastIndexOf(' ');
        if (lastSpace >= 2)
        {
            if (PartyRoles.Contains(t[(lastSpace + 1)..])) return true;
            var secondLast = t.LastIndexOf(' ', lastSpace - 1);
            if (secondLast >= 0 && PartyRoles.Contains(t[(secondLast + 1)..])) return true;
        }
        return false;
    }

    private static bool IsAllUpperLetters(string t)
    {
        if (t.Length == 0) return false;
        foreach (var c in t)
        {
            if (char.IsLetter(c) && !char.IsUpper(c)) return false;
            if (!char.IsLetter(c) && c is not (' ' or '&' or '.' or '\'' or '-' or '/')) return false;
        }
        return true;
    }

    private static readonly HashSet<string> PartyRoles = new(StringComparer.Ordinal)
    {
        "PLAINTIFF", "DEFENDANT", "RESPONDENT", "PETITIONER", "APPELLANT",
        "ACCUSED", "APPLICANT", "WITNESS", "EXHIBITOR", "GUARANTOR", "SURETY",
        "LESSOR", "LESSEE", "VENDOR", "PURCHASER", "INSOLVENT", "DECEASED",
        "INTERESTED PARTY", "JUDGMENT CREDITOR", "JUDGMENT DEBTOR"
    };

    /// <summary>
    /// P0-01 CONSERVATIVE hyphenation: a line ending in "-" joins the next
    /// line WITHOUT inserting or removing any character — the hyphen is
    /// always preserved exactly as the document shows it. A hyphen preceded
    /// by a space is a dash (joins with a space); a hyphen glued to a word is
    /// a compound/identifier ("GH-SC", "inter-pretation") and joins with no
    /// space. Genuine hyphens and identifiers are never rewritten.
    /// </summary>
    public static string JoinParagraphLines(List<LayoutLine> lines)
    {
        var sb = new StringBuilder();
        for (var i = 0; i < lines.Count; i++)
        {
            var text = lines[i].Text.TrimEnd();
            if (sb.Length == 0)
            {
                sb.Append(text);
            }
            else if (sb[^1] == '-' && text.Length > 0)
            {
                // dash vs glued compound — never remove the hyphen
                if (sb.Length >= 2 && sb[^2] == ' ') sb.Append(' ');
                sb.Append(text);
            }
            else
            {
                sb.Append(' ').Append(text);
            }
        }
        return sb.ToString().Trim();
    }

    /// <summary>Size-based heading signal (font size well above body).</summary>
    private static bool IsHeadingSize(LayoutLine line, double bodySize) =>
        line.FontSize >= bodySize * 1.25 && line.Text.Trim().Length <= 200;

    /// <summary>Backwards-compatible alias: a line/block starting an
    /// enumeration marker is a list item (P0-01 marker grammar).</summary>
    internal static bool IsListItem(string text) => ParseMarker(text) != null;

    private static bool IsPageNumber(LayoutLine line, double pageHeight)
    {
        var t = line.Text.Trim();
        if (t.Length is < 1 or > 12) return false;
        if (!t.All(char.IsAsciiDigit)) return false;
        // only near the very top or bottom of the page
        return line.Top < pageHeight * 0.08 || line.Top > pageHeight * 0.90;
    }

    // ---------------------------------------------------------------- stats

    public static double MedianFontSize(IReadOnlyList<TextAtom> atoms)
    {
        var sizes = atoms.Select(a => a.FontSize).Where(s => s > 0).OrderBy(s => s).ToList();
        if (sizes.Count == 0) return 12.0;
        return sizes[sizes.Count / 2];
    }

    internal static double BodyFontSize(List<LayoutLine> lines)
    {
        var weighted = new List<double>();
        foreach (var line in lines)
            for (var i = 0; i < Math.Min(line.Text.Length, 80); i++) weighted.Add(line.FontSize);
        if (weighted.Count == 0) return 12.0;
        var ordered = weighted.OrderBy(v => v).ToList();
        return ordered[ordered.Count / 2];
    }

    internal static double MedianLineSpacing(List<LayoutLine> lines)
    {
        var deltas = new List<double>();
        for (var i = 1; i < lines.Count; i++)
        {
            var d = lines[i].Top - lines[i - 1].Top;
            if (d > 0 && d < 80) deltas.Add(d);
        }
        if (deltas.Count == 0) return 14.0;
        var ordered = deltas.OrderBy(d => d).ToList();
        return ordered[ordered.Count / 2];
    }

    private static double MaxFontSize(List<TextAtom> atoms) => atoms.Max(a => a.FontSize);

    private static double Median(IEnumerable<double> values)
    {
        var ordered = values.OrderBy(v => v).ToList();
        return ordered.Count == 0 ? 0 : ordered[ordered.Count / 2];
    }
}
