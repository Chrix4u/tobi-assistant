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
        var blocks = BuildBlocks(lines, bodySize, spacing, pageHeight);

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

    // ---------------------------------------------------------------- blocks

    internal static List<LayoutBlock> BuildBlocks(
        List<LayoutLine> orderedLines, double bodySize, double spacing, double pageHeight)
    {
        var blocks = new List<LayoutBlock>();
        var paragraph = new List<LayoutLine>();
        var flowLeft = orderedLines.Count > 0 ? orderedLines.Min(l => l.X) : 0;
        // Adaptive paragraph detection: a line starts a new paragraph when
        // the vertical gap JUMPS relative to the previous line-to-line gap
        // (typeset paragraphs separate with extra leading), when it is
        // first-line indented, or when the font size signals a heading. A
        // fixed multiple of the page median fails on documents that mix
        // wrapped lines with paragraph gaps of the same order.
        double? previousGap = null;

        void Flush()
        {
            if (paragraph.Count == 0) return;
            var text = JoinParagraphLines(paragraph);
            if (!string.IsNullOrWhiteSpace(text))
            {
                var kind = ClassifyBlock(paragraph, text, bodySize, pageHeight);
                blocks.Add(new LayoutBlock(kind, text, orderedLines.IndexOf(paragraph[0])));
            }
            paragraph = new List<LayoutLine>();
        }

        LayoutLine? previous = null;
        foreach (var line in orderedLines)
        {
            if (IsPageNumber(line, pageHeight))
            {
                Flush();
                blocks.Add(new LayoutBlock(BlockKind.PageNumber, line.Text, orderedLines.IndexOf(line)));
                previous = line;
                previousGap = null;
                continue;
            }

            if (previous != null && previous.Kind != LineKind.PageNumber)
            {
                var gap = line.Top - previous.Top;
                var indent = line.X - flowLeft;
                var previousIndent = previous.X - flowLeft;
                var startsNew =
                    (previousGap != null && gap > previousGap.Value * 1.4 && gap > bodySize * 1.2) ||
                    (indent > bodySize * 0.6 && previousIndent <= bodySize * 0.3) ||
                    IsHeading(line, bodySize) != IsHeading(previous, bodySize);
                if (startsNew) Flush();
                previousGap = gap;
            }

            paragraph.Add(line);
            previous = line;
        }
        Flush();
        return blocks;
    }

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
            else if (text.Length > 0 && sb[^1] == '-' && text[0] is >= 'a' and <= 'z')
            {
                // de-hyphenate typeset word breaks (restores the real content)
                sb.Length -= 1;
                sb.Append(text);
            }
            else
            {
                sb.Append(' ').Append(text);
            }
        }
        return sb.ToString().Trim();
    }

    private static BlockKind ClassifyBlock(List<LayoutLine> lines, string text, double bodySize, double pageHeight)
    {
        if (IsPageNumber(lines[0], pageHeight)) return BlockKind.PageNumber;
        if (IsListItem(text)) return BlockKind.ListItem;
        if (lines.Any(l => IsHeading(l, bodySize)) && text.Length <= 400) return BlockKind.Heading;
        return BlockKind.Paragraph;
    }

    private static bool IsHeading(LayoutLine line, double bodySize) =>
        line.FontSize >= bodySize * 1.25 && line.Text.Trim().Length <= 200;

    internal static bool IsListItem(string text)
    {
        var t = text.TrimStart();
        if (t.Length == 0) return false;
        if (t[0] is '•' or '-' or '–' or '▪' or '·' or '\u25AA' or '\u2023') return true;
        if (t.Length >= 2 && char.IsAsciiDigit(t[0]) && (t[1] == '.' || t[1] == ')')) return t.Length <= 6 || t[2] == ' ';
        if (t.Length >= 2 && t[0] is >= 'a' and <= 'z' && (t[1] == '.' || t[1] == ')')) return t.Length <= 6 || t[2] == ' ';
        // parenthesized legal forms: "(a) …", "(1) …"
        if (t.Length >= 3 && t[0] == '(' &&
            (char.IsAsciiDigit(t[1]) || t[1] is >= 'a' and <= 'z') && t[2] == ')')
            return t.Length <= 7 || t[3] == ' ';
        return false;
    }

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
