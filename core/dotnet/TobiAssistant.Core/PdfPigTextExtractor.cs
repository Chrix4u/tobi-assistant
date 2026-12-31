using UglyToad.PdfPig;

namespace TobiAssistant.Core;

/// <summary>
/// Native text extraction for text-based PDFs (Apache PdfPig, core/contracts:
/// IDocumentParser v1). Letters are grouped into lines and lines into
/// paragraphs by vertical gap, preserving reading order for the reader.
/// </summary>
public static class PdfPigTextExtractor
{
    /// <summary>Extracts the text of one page, with paragraphs as blocks.</summary>
    public static string ExtractPageText(byte[] pdfBytes, int pageIndex)
    {
        using var document = PdfDocument.Open(pdfBytes);
        if (pageIndex < 0 || pageIndex >= document.NumberOfPages)
            return string.Empty;
        var page = document.GetPage(pageIndex + 1); // PdfPig is 1-based
        return LettersToParagraphText(page.Letters);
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

    /// <summary>
    /// Groups letters into lines (same baseline within tolerance) then into
    /// paragraphs (vertical gap larger than ~1.6 line heights starts a new one).
    /// </summary>
    public static string LettersToParagraphText(IEnumerable<UglyToad.PdfPig.Content.Letter> letters)
    {
        var letterList = letters.Where(l => !string.IsNullOrWhiteSpace(l.Value)).ToList();
        if (letterList.Count == 0) return string.Empty;

        var lines = new List<(double Y, string Text)>();
        var currentLine = new List<UglyToad.PdfPig.Content.Letter>();
        double currentY = double.NaN;

        foreach (var letter in letterList.OrderBy(l => -l.BoundingBox.Top).ThenBy(l => l.BoundingBox.Left))
        {
            var y = letter.BoundingBox.Top;
            if (double.IsNaN(currentY) || Math.Abs(y - currentY) <= 2.5)
            {
                currentLine.Add(letter);
                if (double.IsNaN(currentY)) currentY = y;
            }
            else
            {
                lines.Add((currentY, LineText(currentLine)));
                currentLine = new List<UglyToad.PdfPig.Content.Letter> { letter };
                currentY = y;
            }
        }
        if (currentLine.Count > 0) lines.Add((currentY, LineText(currentLine)));

        // Paragraph assembly: blank line between blocks separated by big gaps.
        var sb = new System.Text.StringBuilder();
        for (var i = 0; i < lines.Count; i++)
        {
            sb.Append(lines[i].Text);
            if (i < lines.Count - 1)
            {
                var gap = lines[i].Y - lines[i + 1].Y;
                sb.Append(gap > 16 ? "\n\n" : '\n');
            }
        }
        return sb.ToString();
    }

    private static string LineText(List<UglyToad.PdfPig.Content.Letter> letters)
    {
        var sb = new System.Text.StringBuilder();
        UglyToad.PdfPig.Content.Letter? previous = null;
        foreach (var letter in letters.OrderBy(l => l.BoundingBox.Left))
        {
            if (previous != null)
            {
                var gap = letter.BoundingBox.Left - previous.BoundingBox.Right;
                if (gap > previous.FontSize * 0.25 && !char.IsWhiteSpace(letter.Value[0]) &&
                    previous.Value.LastOrDefault() is var lastCh && !char.IsWhiteSpace(lastCh))
                {
                    sb.Append(' ');
                }
            }
            sb.Append(letter.Value);
            previous = letter;
        }
        return sb.ToString().Trim();
    }
}
