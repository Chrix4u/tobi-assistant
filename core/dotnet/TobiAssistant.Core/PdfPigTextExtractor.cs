using UglyToad.PdfPig;

namespace TobiAssistant.Core;

/// <summary>
/// Native text extraction for text-based PDFs (Apache PdfPig, core/contracts:
/// IDocumentParser v1). TA-001A §1: letters are fed into the shared
/// TextLayoutEngine, whose ADAPTIVE layout reconstruction replaces the old
/// fixed-gap heuristics — preserving word boundaries, paragraphs, headings,
/// lists, columns and tables on both platforms identically.
/// </summary>
public static class PdfPigTextExtractor
{
    /// <summary>Full layout reconstruction of one page.</summary>
    public static PageLayout ExtractPageLayout(byte[] pdfBytes, int pageIndex)
    {
        using var document = PdfDocument.Open(pdfBytes);
        if (pageIndex < 0 || pageIndex >= document.NumberOfPages)
            return new PageLayout(string.Empty, new List<LayoutLine>(), new List<LayoutBlock>());
        var page = document.GetPage(pageIndex + 1); // PdfPig is 1-based
        return AnalyzeLetters(page.Letters, page.Width, page.Height);
    }

    public static PageLayout ExtractPageLayout(string pdfPath, int pageIndex) =>
        ExtractPageLayout(File.ReadAllBytes(pdfPath), pageIndex);

    /// <summary>Engine entry for an already-opened page (used by reprocessing).</summary>
    public static PageLayout AnalyzeLetters(
        IReadOnlyList<UglyToad.PdfPig.Content.Letter> letters, double pageWidth, double pageHeight)
    {
        var atoms = new List<TextAtom>(letters.Count);
        foreach (var letter in letters)
        {
            if (string.IsNullOrEmpty(letter.Value)) continue;
            // PdfPig is bottom-left origin; the engine works top-down.
            // X..EndX is the PEN ADVANCE interval (StartBaseLine..EndBaseLine),
            // not the ink box: consecutive glyphs in a word then show ~zero
            // gap and word boundaries separate cleanly at any font (§1).
            var baselineTopDown = pageHeight - letter.StartBaseLine.Y;
            atoms.Add(new TextAtom(
                letter.Value,
                letter.StartBaseLine.X,
                letter.EndBaseLine.X,
                baselineTopDown,
                letter.FontSize > 0 ? letter.FontSize : 12.0,
                letter.FontName));
        }
        return TextLayoutEngine.Analyze(atoms, pageWidth, pageHeight);
    }

    /// <summary>Reading text of one page (blocks joined by blank lines).</summary>
    public static string ExtractPageText(byte[] pdfBytes, int pageIndex)
    {
        var layout = ExtractPageLayout(pdfBytes, pageIndex);
        return layout.ReadingText;
    }

    public static string ExtractPageText(string pdfPath, int pageIndex) =>
        ExtractPageText(File.ReadAllBytes(pdfPath), pageIndex);

    public static int GetPageCount(byte[] pdfBytes)
    {
        using var document = PdfDocument.Open(pdfBytes);
        return document.NumberOfPages;
    }

    /// <summary>
    /// TA-001A P0-1: true when the page embeds a content image (large
    /// enough to be a photo, chart or scan — not a logo, bullet or rule).
    /// Used together with the native text length to classify each page.
    /// </summary>
    public static bool HasContentImage(byte[] pdfBytes, int pageIndex)
    {
        try
        {
            using var document = PdfDocument.Open(pdfBytes);
            if (pageIndex < 0 || pageIndex >= document.NumberOfPages) return false;
            var page = document.GetPage(pageIndex + 1); // PdfPig is 1-based
            foreach (var image in page.GetImages())
            {
                if (ImportPolicy.IsContentImage(image.WidthInSamples, image.HeightInSamples))
                    return true;
            }
            return false;
        }
        catch
        {
            return false;
        }
    }
}
