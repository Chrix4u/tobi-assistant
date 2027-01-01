using System.Text.Json;

namespace TobiAssistant.Core;

/// <summary>
/// TA-001A §1: reprocesses shift sentence indexes, so bookmarks recorded
/// before a reprocess must be RELOCATED, not dropped. C# twin of the Kotlin
/// BookmarkRelocator — same strategy: exact text on the original page, then
/// anywhere, then page-level fallback (reported as downgraded).
/// </summary>
public static class BookmarkRelocator
{
    public sealed record Result(int GlobalSentenceIndex, bool Relocated);

    public static Result Relocate(string? anchor, int oldPageIndex, SentenceIndex index)
    {
        var target = (anchor ?? "").Trim();
        if (target.Length > 0)
        {
            foreach (var sentence in index.Sentences)
                if (sentence.PageIndex == oldPageIndex && sentence.Text.Trim() == target)
                    return new Result(sentence.GlobalIndex, true);
            foreach (var sentence in index.Sentences)
                if (sentence.Text.Trim() == target)
                    return new Result(sentence.GlobalIndex, true);
        }
        return new Result(index.FirstOfPage(oldPageIndex), false);
    }
}

/// <summary>
/// Layout JSON v2 codec (§1) — C# twin of the Kotlin PageLayoutJson.
/// v2 carries the engine's lines and blocks in PDF points (top-down origin)
/// plus the page size in points. Legacy v1 rows (array of OCR pixel boxes)
/// remain readable.
/// </summary>
public static class PageLayoutJson
{
    public sealed record Parsed(double PageWidth, double PageHeight,
        IReadOnlyList<LayoutLine> Lines, IReadOnlyList<LayoutBlock> Blocks);

    public static string Encode(PageLayout layout, double pageWidth, double pageHeight)
    {
        var payload = new
        {
            v = 2,
            pw = pageWidth,
            ph = pageHeight,
            lines = layout.Lines.Select(l => new
            {
                t = l.Text, x = l.X, y = l.Top, w = l.Width, h = l.Height, s = l.FontSize, k = (int)l.Kind
            }),
            blocks = layout.Blocks.Select(b => new { k = (int)b.Kind, t = b.Text, fl = b.FirstLineIndex })
        };
        return JsonSerializer.Serialize(payload);
    }

    public static string EncodeOcrLines(
        IReadOnlyList<OcrLine> lines, int bitmapWidth, int bitmapHeight,
        double pageWidth, double pageHeight)
    {
        var sx = bitmapWidth > 0 ? pageWidth / bitmapWidth : 1.0;
        var sy = bitmapHeight > 0 ? pageHeight / bitmapHeight : 1.0;
        var payload = new
        {
            v = 2,
            pw = pageWidth,
            ph = pageHeight,
            lines = lines.Where(l => !string.IsNullOrWhiteSpace(l.Text)).Select(l => new
            {
                t = l.Text, x = l.X * sx, y = l.Y * sy, w = l.Width * sx, h = l.Height * sy,
                s = l.Height * sy * 0.8, k = 0
            }),
            blocks = Array.Empty<object>()
        };
        return JsonSerializer.Serialize(payload);
    }

    public static Parsed? Parse(string? json)
    {
        if (string.IsNullOrWhiteSpace(json)) return null;
        try
        {
            var trimmed = json.Trim();
            return trimmed.StartsWith('[') ? ParseLegacyArray(trimmed) : ParseV2(trimmed);
        }
        catch
        {
            return null;
        }
    }

    private static Parsed ParseV2(string json)
    {
        using var document = JsonDocument.Parse(json);
        var root = document.RootElement;
        var lines = new List<LayoutLine>();
        if (root.TryGetProperty("lines", out var lineArray))
        {
            foreach (var element in lineArray.EnumerateArray())
            {
                lines.Add(new LayoutLine(
                    GetString(element, "t"),
                    GetDouble(element, "x"),
                    GetDouble(element, "y"),
                    GetDouble(element, "w"),
                    GetDouble(element, "h"),
                    GetDouble(element, "s", 12.0),
                    (LineKind)GetInt(element, "k")));
            }
        }
        var blocks = new List<LayoutBlock>();
        if (root.TryGetProperty("blocks", out var blockArray))
        {
            foreach (var element in blockArray.EnumerateArray())
            {
                blocks.Add(new LayoutBlock(
                    (BlockKind)GetInt(element, "k"),
                    GetString(element, "t"),
                    GetInt(element, "fl")));
            }
        }
        return new Parsed(
            GetDouble(root, "pw", 595.0), GetDouble(root, "ph", 842.0), lines, blocks);
    }

    private static Parsed ParseLegacyArray(string json)
    {
        using var document = JsonDocument.Parse(json);
        var lines = new List<LayoutLine>();
        foreach (var element in document.RootElement.EnumerateArray())
        {
            var h = GetDouble(element, "h", 12.0);
            lines.Add(new LayoutLine(
                GetString(element, "t"),
                GetDouble(element, "x"),
                GetDouble(element, "y"),
                GetDouble(element, "w"),
                h, h, LineKind.Body));
        }
        return new Parsed(0, 0, lines, Array.Empty<LayoutBlock>());
    }

    private static string GetString(JsonElement element, string name) =>
        element.TryGetProperty(name, out var value) ? value.GetString() ?? "" : "";

    private static double GetDouble(JsonElement element, string name, double fallback = 0) =>
        element.TryGetProperty(name, out var value) && value.ValueKind == JsonValueKind.Number
            ? value.GetDouble()
            : fallback;

    private static int GetInt(JsonElement element, string name, int fallback = 0) =>
        element.TryGetProperty(name, out var value) && value.ValueKind == JsonValueKind.Number
            ? value.GetInt32()
            : fallback;
}
