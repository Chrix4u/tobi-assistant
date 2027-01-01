namespace TobiAssistant.Core;

/// <summary>
/// Core in-memory document model shared by every Tobi Assistant module.
/// Mirrors the Kotlin domain model in apps/android (core/contracts v1).
/// </summary>
public sealed class TobiDocument
{
    public long Id { get; init; }
    public string Title { get; init; } = "";
    public IReadOnlyList<TobiPage> Pages { get; init; } = Array.Empty<TobiPage>();

    public int PageCount => Pages.Count;

    private IReadOnlyList<FlatParagraph>? _flatParagraphs;

    public IReadOnlyList<FlatParagraph> FlatParagraphs =>
        _flatParagraphs ??= Pages
            .SelectMany((page, pageIndex) =>
                page.Paragraphs.Select((text, paragraphIndex) =>
                    new FlatParagraph(pageIndex, paragraphIndex, text)))
            .ToList();
}

public sealed class TobiPage
{
    public int PageIndex { get; init; }
    public string Text { get; init; } = "";
    public IReadOnlyList<string> Paragraphs { get; init; } = Array.Empty<string>();

    /// <summary>Relative path of the stored page image (JPEG), when one exists.</summary>
    public string? ImagePath { get; init; }

    public int ImageWidth { get; init; }
    public int ImageHeight { get; init; }

    /// <summary>OCR line layout (JSON), when the page came from OCR.</summary>
    public string? LayoutJson { get; init; }

    public bool FromOcr { get; init; }

    /// <summary>True when recognition confidence was low on this page
    /// (TA-001A P0-6; surfaced to the user by the reader).</summary>
    public bool LowConfidence { get; init; }

    /// <summary>TA-001A §1: raw native text layer, line-faithful, preserved
    /// verbatim even when unreliable and re-read with OCR.</summary>
    public string? RawText { get; init; }

    /// <summary>Reconstructed blocks (heading/paragraph/list), when the
    /// layout engine ran on this page (§1).</summary>
    public IReadOnlyList<LayoutBlock> Blocks { get; init; } = Array.Empty<LayoutBlock>();

    /// <summary>Line boxes in PDF points (top-down) for original-view
    /// highlighting (§1).</summary>
    public IReadOnlyList<LayoutLine> Lines { get; init; } = Array.Empty<LayoutLine>();
}

public sealed record FlatParagraph(int PageIndex, int ParagraphIndex, string Text);

/// <summary>One addressable reading unit: a sentence inside a paragraph.</summary>
public sealed record SentenceRef(
    int GlobalIndex,
    int PageIndex,
    int ParagraphIndex,
    int SentenceIndex,
    string Text);

public sealed class SentenceIndex
{
    public IReadOnlyList<SentenceRef> Sentences { get; }
    public int Size => Sentences.Count;

    public SentenceIndex(IReadOnlyList<SentenceRef> sentences) => Sentences = sentences;

    public SentenceRef? At(int globalIndex) =>
        globalIndex >= 0 && globalIndex < Sentences.Count ? Sentences[globalIndex] : null;

    public int FirstOfParagraph(int globalIndex)
    {
        var current = At(globalIndex) ?? Sentences.FirstOrDefault();
        if (current is null) return 0;
        var i = globalIndex;
        while (i > 0)
        {
            var prev = Sentences[i - 1];
            if (prev.PageIndex != current.PageIndex || prev.ParagraphIndex != current.ParagraphIndex) break;
            i--;
        }
        return i;
    }

    public int FirstOfNextParagraph(int globalIndex)
    {
        var current = At(globalIndex) ?? Sentences.FirstOrDefault();
        if (current is null) return globalIndex;
        for (var i = globalIndex; i < Sentences.Count; i++)
        {
            var s = Sentences[i];
            if (s.PageIndex != current.PageIndex || s.ParagraphIndex != current.ParagraphIndex) return i;
        }
        return globalIndex;
    }

    public int FirstOfPage(int pageIndex)
    {
        var index = Sentences.ToList().FindIndex(s => s.PageIndex == pageIndex);
        return index >= 0 ? index : 0;
    }

    public int IndexOfParagraph(FlatParagraph paragraph) =>
        Sentences.ToList().FindIndex(s =>
            s.PageIndex == paragraph.PageIndex && s.ParagraphIndex == paragraph.ParagraphIndex);
}

public sealed record SearchHit(
    int PageIndex,
    int ParagraphIndex,
    int SentenceIndex,
    int GlobalSentenceIndex,
    string ParagraphText,
    int MatchStart,
    int MatchEnd);

/// <summary>A recognized OCR line positioned in page pixels.</summary>
public sealed record OcrLine(string Text, float X, float Y, float Width, float Height, float? Confidence = null);
