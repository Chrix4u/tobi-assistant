using System.Text;

namespace TobiAssistant.Core;

/// <summary>
/// Merges OCR text recognized on a mixed-content page into its native text
/// without duplicating anything (TA-001A P0-1). Pure logic, unit-tested;
/// Kotlin twin: domain/NativeOcrMerger.kt.
/// </summary>
public static class NativeOcrMerger
{
    /// <summary>
    /// Aggressive normalization for duplicate detection: lowercase, letters
    /// and digits only (spacing and punctuation differences disappear).
    /// </summary>
    public static string NormalizeForCompare(string? s)
    {
        if (string.IsNullOrEmpty(s)) return string.Empty;
        var sb = new StringBuilder(s.Length);
        foreach (var c in s)
        {
            if (char.IsAsciiLetterOrDigit(c)) sb.Append(char.ToLowerInvariant(c));
            else if (char.IsLetterOrDigit(c)) sb.Append(char.ToLowerInvariant(c));
        }
        return sb.ToString();
    }

    /// <summary>
    /// Keeps only OCR lines that are NOT already present in the native text
    /// (i.e. text recognized from embedded images). Short lines and
    /// duplicates are dropped.
    /// </summary>
    public static List<string> ExtractImageText(string nativeText, IEnumerable<string> ocrLines)
    {
        var nativeBlob = NormalizeForCompare(nativeText);
        var seen = new HashSet<string>();
        var result = new List<string>();
        foreach (var raw in ocrLines)
        {
            var trimmed = (raw ?? string.Empty).Trim();
            if (trimmed.Length == 0) continue;
            var norm = NormalizeForCompare(trimmed);
            if (norm.Length < 3) continue;              // too short to trust as image text
            if (nativeBlob.Contains(norm)) continue;    // already in the native text
            if (!seen.Add(norm)) continue;              // duplicate OCR line
            result.Add(trimmed);
        }
        return result;
    }

    /// <summary>Native text first (reading order), then unique image text.</summary>
    public static string Merge(string nativeText, List<string> imageTextLines) =>
        imageTextLines.Count == 0
            ? nativeText
            : nativeText + "\n\n" + string.Join("\n", imageTextLines);

    /// <summary>
    /// P0-03 box-aware variant: keeps the OCR lines NOT already present in
    /// the native text together WITH their pixel boxes, so the image-only
    /// content can be encoded into the page's reading blocks instead of
    /// being invisible to the reader. Same filters as ExtractImageText.
    /// </summary>
    public static List<OcrLine> ExtractImageLines(string nativeText, IEnumerable<OcrLine> ocrLines)
    {
        var nativeBlob = NormalizeForCompare(nativeText);
        var seen = new HashSet<string>();
        var result = new List<OcrLine>();
        foreach (var line in ocrLines)
        {
            var trimmed = (line.Text ?? string.Empty).Trim();
            if (trimmed.Length == 0) continue;
            var norm = NormalizeForCompare(trimmed);
            if (norm.Length < 3) continue;              // too short to trust as image text
            if (nativeBlob.Contains(norm)) continue;    // already in the native text
            if (!seen.Add(norm)) continue;              // duplicate OCR line
            result.Add(line with { Text = trimmed });
        }
        return result;
    }
}
