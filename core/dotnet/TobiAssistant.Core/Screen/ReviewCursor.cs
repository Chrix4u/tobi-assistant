using System.Globalization;

namespace TobiAssistant.Core.Screen;

// ======================================================================
// TA-MASTER-004 P1 — review cursor, table navigation, command bindings,
// notification policy and window list. Platform-neutral decisions shared by
// the Windows (UI Automation) and Android (AccessibilityService) adapters.
// ======================================================================

/// <summary>Unit the review cursor moves by.</summary>
public enum ReviewGranularity { Character, Word, Line, Paragraph }

/// <summary>The unit at the review position. Offsets are character offsets into the reviewed text.</summary>
public sealed record ReviewUnit(
    ReviewGranularity Granularity, string Text, int Start, int End,
    int Index, int Count,        // "word 3 of 7"
    int LineIndex, int LineCount // "line 2 of 5"
);

/// <summary>
/// Review cursor: moves through a text by character, word, line or paragraph
/// without moving the user's caret (the text is only read, never changed).
/// Positions are clamped to the text; moving past an edge returns the same
/// position so the caller can say "end of line" / "start of document".
/// </summary>
public static class ReviewCursor
{
    /// <summary>The unit at <paramref name="position"/> (snapped forward to the start of the unit).</summary>
    public static ReviewUnit? UnitAt(string? text, int position, ReviewGranularity granularity)
    {
        if (string.IsNullOrEmpty(text)) return null;
        var p = Math.Clamp(position, 0, text.Length);
        var lines = Lines(text);
        var lineIndex = LineOfOffset(lines, p);
        switch (granularity)
        {
            case ReviewGranularity.Character:
            {
                var starts = TextElementStarts(text);
                var idx = starts.FindIndex(s => s >= p);
                if (idx < 0) return null;
                var start = starts[idx];
                var end = idx + 1 < starts.Count ? starts[idx + 1] : text.Length;
                var inLine = CountBefore(starts, lines[lineIndex].start, lines[lineIndex].end);
                return new ReviewUnit(granularity, text[start..end], start, end, CountBefore(starts, lines[lineIndex].start, start) + 1, inLine, lineIndex + 1, lines.Count);
            }
            case ReviewGranularity.Word:
            {
                var (ls, le) = lines[lineIndex];
                var words = WordSpans(text, ls, le);
                var i = words.FindIndex(w => w.end > p);            // on whitespace: the next word on this line
                if (i < 0) i = words.Count - 1;
                if (words.Count == 0) return null;
                var w = words[i];
                return new ReviewUnit(granularity, text[w.start..w.end], w.start, w.end, i + 1, words.Count, lineIndex + 1, lines.Count);
            }
            case ReviewGranularity.Line:
            {
                var (s, e) = lines[lineIndex];
                return new ReviewUnit(granularity, text[s..e].TrimEnd('\r'), s, e, lineIndex + 1, lines.Count, lineIndex + 1, lines.Count);
            }
            default:
            {
                var paras = Paragraphs(text);
                var i = paras.FindIndex(x => x.end > p);
                if (i < 0) i = paras.Count - 1;
                var (ps, pe) = paras[Math.Max(0, i)];
                return new ReviewUnit(granularity, text[ps..pe].Trim(), ps, pe, i + 1, paras.Count, lineIndex + 1, lines.Count);
            }
        }
    }

    /// <summary>Position of the next/previous unit; the same position when already at the edge.</summary>
    public static int Move(string? text, int position, ReviewGranularity granularity, bool forward)
    {
        if (string.IsNullOrEmpty(text)) return 0;
        var unit = UnitAt(text, position, granularity);
        if (unit == null) return forward ? text.Length : 0;
        if (granularity == ReviewGranularity.Character)
        {
            var starts = TextElementStarts(text);
            var idx = starts.IndexOf(unit.Start);
            return forward ? (idx + 1 < starts.Count ? starts[idx + 1] : unit.Start)
                           : (idx > 0 ? starts[idx - 1] : unit.Start);
        }
        if (granularity == ReviewGranularity.Word)
        {
            var (ls, le) = Lines(text)[unit.LineIndex - 1];
            var words = WordSpans(text, ls, le);
            var idx = unit.Index - 1;
            if (forward) return idx + 1 < words.Count ? words[idx + 1].start : unit.Start;
            return idx > 0 ? words[idx - 1].start : unit.Start;
        }
        if (granularity == ReviewGranularity.Line)
        {
            var lines = Lines(text);
            var idx = unit.LineIndex - 1;
            if (forward) return idx + 1 < lines.Count ? lines[idx + 1].start : unit.Start;
            return idx > 0 ? lines[idx - 1].start : unit.Start;
        }
        var paras = Paragraphs(text);
        var pi = unit.Index - 1;
        if (forward) return pi + 1 < paras.Count ? paras[pi + 1].start : unit.Start;
        return pi > 0 ? paras[pi - 1].start : unit.Start;
    }

    /// <summary>Speaks the reviewed unit: "word 3 of 7: fox", "line 2 of 5: …", "capital F".</summary>
    public static string Describe(ReviewUnit unit, PunctuationMode punctuation)
    {
        switch (unit.Granularity)
        {
            case ReviewGranularity.Character:
            {
                var focused = new AccessibilityNode { Id = "review", Role = AccessibilityRole.EditableText };
                if (unit.Text.Length == 1 && char.IsUpper(unit.Text[0]))
                    return "capital " + ScreenReaderFormatter.EchoCharacter(unit.Text[0], focused, EchoMode.Characters);
                var spoken = ScreenReaderFormatter.EchoCharacter(unit.Text.Length == 1 ? unit.Text[0] : ' ', focused, EchoMode.Characters);
                return unit.Text.Length > 1 ? unit.Text : spoken ?? unit.Text;
            }
            case ReviewGranularity.Word:
                return $"word {unit.Index} of {unit.Count}: " + ScreenReaderFormatter.ApplyPunctuation(unit.Text, punctuation);
            case ReviewGranularity.Line:
                return $"line {unit.Index} of {unit.Count}: " + ScreenReaderFormatter.ApplyPunctuation(unit.Text, punctuation);
            default:
            {
                var t = unit.Text.Length > 400 ? unit.Text[..400] + "…" : unit.Text;
                return $"paragraph {unit.Index} of {unit.Count}: " + ScreenReaderFormatter.ApplyPunctuation(t, punctuation);
            }
        }
    }

    /// <summary>What to say when the cursor cannot move further.</summary>
    public static string DescribeEdge(bool forward, bool atEndOfText)
        => atEndOfText ? (forward ? "End of text" : "Start of text") : (forward ? "End of line" : "Start of line");

    private static List<int> TextElementStarts(string text)
    {
        var starts = new List<int>(text.Length);
        var e = StringInfo.GetTextElementEnumerator(text);
        while (e.MoveNext()) starts.Add(e.ElementIndex);
        return starts;
    }

    private static int CountBefore(List<int> starts, int from, int? to = null) => starts.Count(s => s >= from && (to == null || s < to));

    /// <summary>Lines as (start, end) with the end excluding the line break; \r\n counts as one break.</summary>
    public static List<(int start, int end)> Lines(string text)
    {
        var list = new List<(int, int)>();
        var s = 0;
        for (var i = 0; i < text.Length; i++)
        {
            if (text[i] == '\n')
            {
                var e = i;
                if (e > s && text[e - 1] == '\r') e--;
                list.Add((s, e));
                s = i + 1;
            }
        }
        list.Add((s, text.Length));
        return list;
    }

    private static int LineOfOffset(List<(int start, int end)> lines, int offset)
    {
        for (var i = 0; i < lines.Count; i++) if (offset >= lines[i].start && offset <= lines[i].end) return i;
        return lines.Count - 1;
    }

    private static List<(int start, int end)> WordSpans(string text, int from, int to)
    {
        var list = new List<(int, int)>();
        var i = from;
        while (i < to)
        {
            while (i < to && char.IsWhiteSpace(text[i])) i++;
            var s = i;
            while (i < to && !char.IsWhiteSpace(text[i])) i++;
            if (i > s) list.Add((s, i));
        }
        return list;
    }

    private static List<(int start, int end)> Paragraphs(string text)
    {
        var list = new List<(int, int)>();
        var lines = Lines(text);
        var i = 0;
        while (i < lines.Count)
        {
            // skip blank lines
            while (i < lines.Count && string.IsNullOrWhiteSpace(text[lines[i].start..lines[i].end])) i++;
            if (i >= lines.Count) break;
            var start = lines[i].start;
            int end;
            while (true)
            {
                end = lines[i].end;
                i++;
                if (i >= lines.Count || string.IsNullOrWhiteSpace(text[lines[i].start..lines[i].end])) break;
            }
            list.Add((start, end));
        }
        return list;
    }
}
