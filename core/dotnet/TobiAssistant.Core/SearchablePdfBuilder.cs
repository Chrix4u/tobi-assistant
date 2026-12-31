using System.Text;

namespace TobiAssistant.Core;

/// <summary>
/// Builds searchable PDFs with NO third-party PDF library:
///  - OCR pages: the original page image is drawn full-page and the recognized
///    lines are written as an INVISIBLE text layer (Tr 3) positioned on their
///    bounding boxes, so the exported PDF looks like the original scan but its
///    text is fully selectable/searchable and screen-reader friendly.
///  - native-text pages: paragraphs are reflowed into visible text pages.
///
/// Output is a valid PDF 1.7 file (Type1 Helvetica, WinAnsiEncoding) verified
/// by unit tests that re-open it with PdfPig and check the extracted text.
/// </summary>
public sealed class SearchablePdfBuilder
{
    private const float PageW = 595f;   // A4 in points
    private const float PageH = 842f;
    private const float Margin = 50f;

    private readonly List<byte[]> _objects = new();      // bodies, index+1 = object number
    private readonly List<int> _pageObjectIndices = new();

    private int _fontObjectIndex = -1;
    // Object numbers are fixed by construction: 1 = catalog, 2 = pages tree.
    private const int CatalogNumber = 1;
    private const int PagesTreeNumber = 2;

    public SearchablePdfBuilder()
    {
        ReserveObject(); // 1: catalog (filled in Build)
        ReserveObject(); // 2: pages tree (filled in Build)
    }

    private int AddObject(byte[] body)
    {
        _objects.Add(body);
        return _objects.Count; // object number
    }

    private int ReserveObject()
    {
        _objects.Add(Array.Empty<byte>());
        return _objects.Count;
    }

    private void FillReserved(int objectNumber, byte[] body) =>
        _objects[objectNumber - 1] = body;

    /// <summary>Adds a page that shows [jpeg] with an invisible OCR text layer.</summary>
    public void AddImagePage(byte[] jpeg, int imageWidth, int imageHeight, IEnumerable<OcrLine> lines)
    {
        if (jpeg is null || jpeg.Length == 0) throw new ArgumentException("JPEG data is required.", nameof(jpeg));
        if (imageWidth <= 0 || imageHeight <= 0)
        {
            (imageWidth, imageHeight) = JpegSize(jpeg);
            if (imageWidth <= 0) throw new ArgumentException("Unknown image dimensions.", nameof(imageWidth));
        }

        // Fit the image inside A4, preserving aspect.
        var drawW = PageW;
        var drawH = PageW * imageHeight / imageWidth;
        if (drawH > PageH)
        {
            drawH = PageH;
            drawW = PageH * imageWidth / imageHeight;
        }
        var marginX = (PageW - drawW) / 2f;
        var marginY = (PageH - drawH) / 2f;
        var scaleX = drawW / imageWidth;
        var scaleY = drawH / imageHeight;

        var content = new StringBuilder();
        content.AppendLine("q");
        content.AppendLine($"{F(drawW)} 0 0 {F(drawH)} {F(marginX)} {F(marginY)} cm");
        content.AppendLine("/Im0 Do");
        content.AppendLine("Q");

        foreach (var line in lines)
        {
            var text = PdfText.Sanitize(line.Text);
            if (text.Length == 0) continue;
            var fontSize = Math.Clamp(line.Height * scaleY * 0.8f, 4f, 36f);
            var pdfX = marginX + line.X * scaleX;
            var pdfY = marginY + drawH - (line.Y + line.Height) * scaleY;
            // Keep the invisible text inside the page.
            var maxWidth = PageW - pdfX;
            var approxWidth = text.Length * fontSize * 0.5f;
            if (approxWidth > maxWidth && approxWidth > 0)
            {
                var fit = (int)(text.Length * (maxWidth / approxWidth));
                text = fit > 0 ? text.Substring(0, fit) : text.Substring(0, 1);
            }
            content.Append("BT\n3 Tr\n/F1 ").Append(F(fontSize)).Append(" Tf\n");
            content.Append(F(pdfX)).Append(' ').Append(F(pdfY)).Append(" Td\n");
            content.Append('(').Append(PdfText.Escape(text)).Append(") Tj\n");
            content.Append("ET\n");
        }

        AddPage(
            contentBody: content.ToString(),
            extraResource: $"/XObject << /Im0 {AddImageXObject(jpeg, imageWidth, imageHeight)} 0 R >>",
            pageWidth: PageW,
            pageHeight: PageH);
    }

    /// <summary>Adds a reflowed, visible text page.</summary>
    public void AddTextPage(string pageText)
    {
        var paragraphs = TextSegmenter.SplitParagraphs(pageText);
        var fontSize = 11f;
        var lineHeight = 15f;
        var maxChars = (int)((PageW - 2 * Margin) / (fontSize * 0.5f));

        var content = new StringBuilder();
        var y = PageH - Margin;

        if (paragraphs.Count == 0)
        {
            // Still emit a valid (empty) page so page counts stay aligned.
            AddPage("", "", PageW, PageH);
            return;
        }

        foreach (var paragraph in paragraphs)
        {
            foreach (var lineText in Wrap(PdfText.Sanitize(paragraph), maxChars))
            {
                if (y < Margin)
                {
                    AddPage(content.ToString(), "", PageW, PageH);
                    content.Clear();
                    y = PageH - Margin;
                }
                content.Append("BT\n/F1 ").Append(F(fontSize)).Append(" Tf\n");
                content.Append(F(Margin)).Append(' ').Append(F(y)).Append(" Td\n");
                content.Append('(').Append(PdfText.Escape(lineText)).Append(") Tj\n");
                content.Append("ET\n");
                y -= lineHeight;
            }
            y -= lineHeight / 2f;
        }
        AddPage(content.ToString(), "", PageW, PageH);
    }

    /// <summary>Serializes the PDF and returns its bytes.</summary>
    public byte[] Build()
    {
        if (_pageObjectIndices.Count == 0) throw new InvalidOperationException("No pages were added.");

        // Fill the catalog and pages tree (objects 1 and 2, reserved in the ctor).
        FillReserved(CatalogNumber, Encoding.ASCII.GetBytes("<< /Type /Catalog /Pages 2 0 R >>"));
        var kids = string.Join(" ", _pageObjectIndices.Select(n => $"{n} 0 R"));
        FillReserved(PagesTreeNumber, Encoding.ASCII.GetBytes(
            $"<< /Type /Pages /Kids [ {kids} ] /Count {_pageObjectIndices.Count} >>"));

        using var output = new MemoryStream();
        output.Write("%PDF-1.7\n%\u00E2\u00E3\u00CF\u00D3\n"u8);

        var offsets = new long[_objects.Count + 1]; // offsets[objectNumber]

        // Font object first (if used).
        int fontNumber;
        if (_fontObjectIndex < 0)
        {
            _fontObjectIndex = ReserveObject();
            FillReserved(_fontObjectIndex, Encoding.ASCII.GetBytes(
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        }
        fontNumber = _fontObjectIndex;

        for (var i = 0; i < _objects.Count; i++)
        {
            var number = i + 1;
            offsets[number] = output.Position;
            output.Write(Encoding.ASCII.GetBytes($"{number} 0 obj\n"));
            var body = _objects[i];
            output.Write(body);
            output.Write(Encoding.ASCII.GetBytes("\nendobj\n"));
        }

        var xrefOffset = output.Position;
        var sb = new StringBuilder();
        sb.Append($"xref\n0 {_objects.Count + 1}\n");
        sb.Append("0000000000 65535 f \n");
        for (var number = 1; number <= _objects.Count; number++)
            sb.Append($"{offsets[number]:D10} 00000 n \n");
        sb.Append($"trailer\n<< /Size {_objects.Count + 1} /Root 1 0 R >>\n");
        sb.Append($"startxref\n{xrefOffset}\n%%EOF\n");
        output.Write(Encoding.ASCII.GetBytes(sb.ToString()));

        return output.ToArray();
    }

    // ------------------------------------------------------------------ internals

    private void AddPage(string contentBody, string extraResource, float pageWidth, float pageHeight)
    {
        if (_fontObjectIndex < 0)
        {
            _fontObjectIndex = ReserveObject();
            FillReserved(_fontObjectIndex, Encoding.ASCII.GetBytes(
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        }

        var pageNumber = ReserveObject();
        var contentNumber = ReserveObject();
        var contentBytes = Encoding.Latin1.GetBytes(contentBody);

        var resources = $"<< /Font << /F1 {_fontObjectIndex} 0 R >> {(extraResource ?? "")} >>";
        FillReserved(pageNumber, Encoding.ASCII.GetBytes(
            $"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {F(pageWidth)} {F(pageHeight)}] " +
            $"/Contents {contentNumber} 0 R /Resources {resources} >>"));
        FillReserved(contentNumber,
            Encoding.ASCII.GetBytes($"<< /Length {contentBytes.Length} >>\nstream\n")
                .Concat(contentBytes)
                .Concat(Encoding.ASCII.GetBytes("\nendstream"))
                .ToArray());
        _pageObjectIndices.Add(pageNumber);
    }

    private int AddImageXObject(byte[] jpeg, int width, int height)
    {
        var header = Encoding.ASCII.GetBytes(
            $"<< /Type /XObject /Subtype /Image /Width {width} /Height {height} " +
            $"/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length {jpeg.Length} >>\nstream\n");
        return AddObject(header.Concat(jpeg).Concat(Encoding.ASCII.GetBytes("\nendstream")).ToArray());
    }

    private static IEnumerable<string> Wrap(string text, int maxChars)
    {
        var words = text.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        var current = new StringBuilder();
        foreach (var word in words)
        {
            var candidate = current.Length == 0 ? word : $"{current} {word}";
            if (candidate.Length > maxChars && current.Length > 0)
            {
                yield return current.ToString();
                current.Clear();
                current.Append(word.Length > maxChars ? word.Substring(0, maxChars) : word);
            }
            else
            {
                current.Clear();
                current.Append(candidate);
            }
        }
        if (current.Length > 0) yield return current.ToString();
    }

    private static string F(float value) =>
        value == MathF.Floor(value) ? ((int)value).ToString() : value.ToString("0.##");

    /// <summary>Parses pixel dimensions out of a baseline JPEG (SOF markers).</summary>
    public static (int Width, int Height) JpegSize(byte[] jpeg)
    {
        try
        {
            var i = 2;
            while (i + 9 < jpeg.Length)
            {
                if (jpeg[i] != 0xFF) { i++; continue; }
                var marker = jpeg[i + 1];
                if (marker is >= 0xC0 and <= 0xCF and not 0xC4 and not 0xC8 and not 0xCC)
                {
                    var height = (jpeg[i + 5] << 8) | jpeg[i + 6];
                    var width = (jpeg[i + 7] << 8) | jpeg[i + 8];
                    return (width, height);
                }
                if (marker is 0xD8 or 0x01 or (>= 0xD0 and <= 0xD7)) { i += 2; continue; }
                var length = (jpeg[i + 2] << 8) | jpeg[i + 3];
                i += 2 + length;
            }
        }
        catch { /* fall through */ }
        return (0, 0);
    }
}

/// <summary>WinAnsi-safe PDF text helpers shared by the exporter.</summary>
public static class PdfText
{
    /// <summary>
    /// Transliterates letters used in Ghanaian names (Ɛ, Ɔ, …) and common
    /// typography, then drops anything Helvetica/WinAnsi cannot encode.
    /// </summary>
    public static string Sanitize(string text)
    {
        if (string.IsNullOrEmpty(text)) return string.Empty;
        var sb = new StringBuilder(text.Length);
        foreach (var c in text)
        {
            switch (c)
            {
                case 'ɛ': case 'ǝ': case 'ə': case 'é': case 'è': case 'ê': case 'ë': sb.Append('e'); continue;
                case 'Ɛ': case 'Ǝ': case 'É': case 'È': case 'Ê': case 'Ë': sb.Append('E'); continue;
                case 'ɔ': case 'ô': case 'ö': sb.Append('o'); continue;
                case 'Ɔ': case 'Ô': case 'Ö': sb.Append('O'); continue;
                case '\u2019': case '\u2018': sb.Append('\''); continue;   // right/left single curly quote
                case '\u201C': case '\u201D': sb.Append('"'); continue;    // left/right double curly quote
                case '–': case '—': sb.Append('-'); continue;
                case '…': sb.Append("..."); continue;
                case 'á': case 'à': case 'â': case 'ã': case 'å': sb.Append('a'); continue;
                case 'Á': case 'À': case 'Â': case 'Ã': case 'Å': sb.Append('A'); continue;
                case 'í': case 'ì': case 'î': case 'ï': sb.Append('i'); continue;
                case 'Í': case 'Ì': case 'Î': case 'Ï': sb.Append('I'); continue;
                case 'ú': case 'ù': case 'û': case 'ü': sb.Append('u'); continue;
                case 'Ú': case 'Ù': case 'Û': case 'Ü': sb.Append('U'); continue;
                case 'ç': sb.Append('c'); continue;
                case 'Ç': sb.Append('C'); continue;
                case 'ñ': sb.Append('n'); continue;
                case 'Ñ': sb.Append('N'); continue;
            }
            if (c >= 32 && c <= 126 || c >= 160 && c <= 255) sb.Append(c);
        }
        return sb.ToString();
    }

    /// <summary>Escapes a string for a PDF literal string.</summary>
    public static string Escape(string text) =>
        text.Replace("\\", "\\\\").Replace("(", "\\(").Replace(")", "\\)");
}
