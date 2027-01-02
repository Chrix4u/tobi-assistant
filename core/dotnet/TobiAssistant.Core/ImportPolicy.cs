namespace TobiAssistant.Core;

/// <summary>
/// Pure import decision rules shared by the importers (TA-001A P0-1/P0-5/P0-6).
/// Identical constants and logic exist in the Kotlin twin
/// (apps/android .../domain/ImportPolicy.kt); both are unit-tested.
/// </summary>
public enum PageKind
{
    /// <summary>Page carries extractable native text and no content images.</summary>
    NativeText,
    /// <summary>Page has native text AND embedded content images (mixed content):
    /// native text is preserved and image text is recognized and merged.</summary>
    Hybrid,
    /// <summary>No (or negligible) native text, but embedded content images:
    /// treat as a scan — render and OCR the whole page.</summary>
    ScannedImage,
    /// <summary>TA-001A §1: the native text layer EXISTS but is unusable
    /// (broken font mapping, replacement/private-use characters, missing
    /// spacing). The page is rendered and OCR'd like a scan; the raw layer
    /// is preserved for transparency and the page is counted as repaired.</summary>
    UnreliableText,
    /// <summary>No native text and no content images: blank/unreadable content;
    /// nothing to recognize, the page is still stored (numbering preserved).</summary>
    Empty
}

public sealed class ImportSummary
{
    public int TotalPages { get; set; }
    /// <summary>Pages that could not be rendered or recognized at all.</summary>
    public int UnreadablePages { get; set; }
    /// <summary>Pages with no readable text (blank or recognition found nothing).</summary>
    public int EmptyPages { get; set; }
    /// <summary>Pages flagged as low-confidence recognition.</summary>
    public int LowConfidencePages { get; set; }
    /// <summary>Mixed-content pages whose embedded image text was merged in.</summary>
    public int HybridPages { get; set; }
    /// <summary>TA-001A §1: pages whose broken text layer was re-read with OCR.</summary>
    public int RepairedPages { get; set; }
    /// <summary>TA-008: extraction warnings from text formats (DOCX/XLSX/PPTX/HTML/EPUB), reported to the user.</summary>
    public List<string> Notes { get; set; } = new();

    public bool HasIssues => UnreadablePages > 0 || EmptyPages > 0 ||
                             LowConfidencePages > 0 || RepairedPages > 0;

    public ImportSummary Add(ImportSummary other)
    {
        TotalPages += other.TotalPages;
        UnreadablePages += other.UnreadablePages;
        EmptyPages += other.EmptyPages;
        LowConfidencePages += other.LowConfidencePages;
        HybridPages += other.HybridPages;
        RepairedPages += other.RepairedPages;
        Notes.AddRange(other.Notes);
        return this;
    }
}

public static class ImportPolicy
{
    /// <summary>Below this many extracted characters a page counts as text-less.</summary>
    public const int MinNativeTextChars = 30;

    /// <summary>Images at least this wide AND tall count as content images
    /// (smaller ones are logos, bullets and rules).</summary>
    public const int ContentImageMinSide = 150;

    /// <summary>...or with at least this pixel area.</summary>
    public const int ContentImageMinArea = 40_000;

    /// <summary>First OCR pass below this many characters triggers the rotation retry.</summary>
    public const int RetryOrientationBelowChars = 40;

    /// <summary>Line confidences below this flag the page as low-confidence
    /// (only when the engine reports valid confidence values).</summary>
    public const float LowConfidenceThreshold = 0.5f;

    public static bool IsContentImage(int widthPx, int heightPx) =>
        (widthPx >= ContentImageMinSide && heightPx >= ContentImageMinSide) ||
        widthPx * (long)heightPx >= ContentImageMinArea;

    /// <summary>
    /// TA-001A §1: classification now takes text-layer reliability into
    /// account. An unreliable layer (broken font mapping) is sent to OCR even
    /// when it "extracts" plenty of characters, so garbage is never read aloud.
    /// </summary>
    public static PageKind Classify(int nativeTextChars, bool hasContentImage, bool nativeReliable = true)
    {
        if (!nativeReliable && nativeTextChars > 0)
            return PageKind.UnreliableText;
        return nativeTextChars >= MinNativeTextChars
            ? (hasContentImage ? PageKind.Hybrid : PageKind.NativeText)
            : (hasContentImage ? PageKind.ScannedImage : PageKind.Empty);
    }

    public static bool IsLowConfidence(int validConfidenceLineCount, int lowConfidenceLineCount) =>
        validConfidenceLineCount > 0 && lowConfidenceLineCount > 0;
}
