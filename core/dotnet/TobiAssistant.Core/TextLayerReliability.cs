using System.Text;

namespace TobiAssistant.Core;

public sealed record ReliabilityReport(bool Reliable, List<string> Reasons)
{
    public static ReliabilityReport Ok => new(true, new List<string>());
}

/// <summary>
/// Detects unusable PDF text layers (TA-001A §1): invalid Unicode, replacement
/// characters, private-use codepoints from faulty font mappings, "cid:" tokens
/// for unmapped glyphs, control-character soup and missing word spacing.
/// When a page is unreliable the importer falls back to OCR of the RENDERED
/// page instead of reading garbage aloud — and the raw layer is preserved for
/// transparency. The detector is deliberately conservative: only unambiguous
/// corruption signals mark a layer unreliable.
/// </summary>
public static class TextLayerReliability
{
    public static ReliabilityReport Evaluate(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) return ReliabilityReport.Ok;

        var reasons = new List<string>();
        var length = text.Length;
        var replacement = 0;
        var privateUse = 0;
        var control = 0;
        var cidTokens = 0;
        var readable = 0;
        var whitespace = 0;

        for (var i = 0; i < length; i++)
        {
            var c = text[i];
            if (c == '\uFFFD') replacement++;
            else if (c >= '\uE000' && c <= '\uF8FF') privateUse++;
            else if (char.IsControl(c) && c is not '\n' and not '\r' and not '\t') control++;
            if (char.IsWhiteSpace(c)) whitespace++;
            if (IsReadable(c)) readable++;
        }

        for (var idx = text.IndexOf("cid:", StringComparison.Ordinal);
             idx >= 0;
             idx = text.IndexOf("cid:", idx + 4, StringComparison.Ordinal))
        {
            cidTokens++;
            if (cidTokens >= 3) break;
        }

        if (replacement > 0)
            reasons.Add($"replacement characters: {replacement}");
        if (privateUse >= Math.Max(3, length * 0.03))
            reasons.Add($"private-use codepoints: {privateUse}");
        if (cidTokens >= 3)
            reasons.Add($"unmapped glyph markers (cid:): {cidTokens}");
        if (control >= Math.Max(2, length * 0.01))
            reasons.Add($"control characters: {control}");
        if (length >= 40 && readable / (double)length < 0.3)
            reasons.Add("garbled text layer (symbol soup)");
        if (length >= 200 && whitespace == 0)
            reasons.Add("no word spacing detected");

        return new ReliabilityReport(reasons.Count == 0, reasons);
    }

    /// <summary>Letters, digits, whitespace and real punctuation are readable;
    /// symbol soup (font-mapping garbage) is not.</summary>
    private static bool IsReadable(char c) =>
        char.IsLetterOrDigit(c) ||
        char.IsWhiteSpace(c) ||
        char.GetUnicodeCategory(c) is System.Globalization.UnicodeCategory.OtherPunctuation
            or System.Globalization.UnicodeCategory.ConnectorPunctuation
            or System.Globalization.UnicodeCategory.DashPunctuation
            or System.Globalization.UnicodeCategory.OpenPunctuation
            or System.Globalization.UnicodeCategory.ClosePunctuation
            or System.Globalization.UnicodeCategory.InitialQuotePunctuation
            or System.Globalization.UnicodeCategory.FinalQuotePunctuation;

    /// <summary>Human-readable summary for diagnostics and the reprocess report.</summary>
    public static string Describe(ReliabilityReport report) =>
        report.Reliable
            ? "text layer reliable"
            : "unreliable text layer: " + string.Join("; ", report.Reasons);
}
