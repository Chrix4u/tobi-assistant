using System.Text;

namespace TobiAssistant.Core;

/// <summary>
/// Builds searchable PDFs with a fully embedded Unicode TrueType font
/// (Identity-H CID encoding + ToUnicode CMap) so Ghanaian letters (Ɛ, Ɔ),
/// currency signs (¢) and typographic quotes survive the export (TA-001A
/// P0-4).
///
///  - OCR pages: the original page image is drawn fitted-and-centered on an
///    A4 page (no cropping, ever — P0-3) with an INVISIBLE text layer
///    (3 Tr) positioned on the recognized line boxes. Long lines shrink to
///    fit and, if still too wide, continue on stacked segments below —
///    nothing is ever truncated (P0-2).
///  - native-text pages: paragraphs are reflowed with real glyph metrics;
///    words longer than a line are hard-broken across lines without losing
///    a single character (P0-2).
///  - an empty page is still emitted as a page so numbering is preserved
///    (P0-5).
///
/// No third-party PDF writer. Output is verified by unit tests that re-open
/// the built PDF with PdfPig and assert on the extracted text.
/// </summary>
public sealed class SearchablePdfBuilder
{
    private const float Margin = 50f;
    private const float BodyFontSize = 11f;
    private const float BodyLineHeight = 15f;

    private readonly TrueTypeFont _font;

    private sealed class MappedText
    {
        public required string SourceText;
        public required string Hex;      // glyph ids, 4 hex digits each
        public float Width1000;          // total advance per 1000 units
    }

    private sealed class PageModel
    {
        public bool IsImage;
        public byte[]? Jpeg;
        public int ImageWidth, ImageHeight;
        public string ContentOps = "";
    }

    private readonly List<PageModel> _pages = new();
    private readonly SortedDictionary<int, int> _usedCodePoints = new(); // codepoint -> gid

    /// <summary>Characters that the embedded font has no glyph for. They are
    /// replaced by a space in the PDF and must be REPORTED by the caller —
    /// never silently discarded (P0-2).</summary>
    public int UnrepresentableCharacters { get; private set; }

    public SearchablePdfBuilder(byte[] ttfData)
    {
        _font = new TrueTypeFont(ttfData);
    }

    // ------------------------------------------------------------------ text mapping

    /// <summary>One UTF-32 code point at [i]: handles surrogate pairs.</summary>
    private static (int codePoint, int chars) CodePointAt(string text, int i)
    {
        var c = text[i];
        if (char.IsHighSurrogate(c) && i + 1 < text.Length && char.IsLowSurrogate(text[i + 1]))
            return (char.ConvertToUtf32(c, text[i + 1]), 2);
        return (c, 1);
    }

    private MappedText Map(string text)
    {
        var sb = new StringBuilder(text.Length * 4);
        float width = 0f;
        var i = 0;
        while (i < text.Length)
        {
            var (cp, chars) = CodePointAt(text, i);
            var (hex, w) = GlyphHexFor(cp);
            sb.Append(hex);
            width += w;
            i += chars;
        }
        return new MappedText { SourceText = text, Hex = sb.ToString(), Width1000 = width };
    }

    private float WidthAt(MappedText mapped, float fontSize) => mapped.Width1000 * fontSize / 1000f;

    /// <summary>Glyph hex + advance (in 1000/em) for one code point.
    /// Unrepresentable code points map to the space glyph and are COUNTED
    /// (P0-2: never silently discarded).</summary>
    private (string hex, float width1000) GlyphHexFor(int codePoint)
    {
        if (!_font.TryGetGlyph(codePoint, out var gid, out var w))
        {
            UnrepresentableCharacters++;
            _font.TryGetGlyph(' ', out gid, out w);
        }
        _usedCodePoints[codePoint] = gid;
        return (gid.ToString("X4"), w);
    }

    private float CodePointWidthAt(int codePoint, float fontSize)
    {
        var (_, w) = GlyphHexFor(codePoint);
        return w * fontSize / 1000f;
    }

    // ------------------------------------------------------------------ public page builders

    /// <summary>Adds a page that shows [jpeg] with an invisible OCR text layer.</summary>
    public void AddImagePage(byte[] jpeg, int imageWidth, int imageHeight, IEnumerable<OcrLine> lines)
    {
        if (jpeg is null || jpeg.Length == 0) throw new ArgumentException("JPEG data is required.", nameof(jpeg));
        if (imageWidth <= 0 || imageHeight <= 0)
        {
            (imageWidth, imageHeight) = JpegSize(jpeg);
            if (imageWidth <= 0) throw new ArgumentException("Unknown image dimensions.", nameof(imageWidth));
        }

        var fit = PdfLayoutMath.FitPage(imageWidth, imageHeight);
        var scaleX = fit.DrawWidth / imageWidth;
        var scaleY = fit.DrawHeight / imageHeight;

        var ops = new StringBuilder();
        ops.Append("q\n");
        ops.Append($"{Fmt(fit.DrawWidth)} 0 0 {Fmt(fit.DrawHeight)} {Fmt(fit.MarginX)} {Fmt(fit.MarginY)} cm\n");
        ops.Append("/Im0 Do\nQ\n");

        foreach (var line in lines)
        {
            var text = (line.Text ?? string.Empty).Trim();
            if (text.Length == 0) continue;
            var mapped = Map(text);

            var boxHeight = line.Height * scaleY;
            var baseSize = Math.Clamp(boxHeight * PdfLayoutMath.LineHeightFontFactor,
                PdfLayoutMath.MinInvisibleFontSize, PdfLayoutMath.MaxInvisibleFontSize);
            var x = fit.MarginX + line.X * scaleX;
            var available = MathF.Max(PdfLayoutMath.PageWidth - x, 8f);
            var fontSize = PdfLayoutMath.FitFontSize(boxHeight, WidthAt(mapped, baseSize), baseSize, available);

            var y = fit.MarginY + fit.DrawHeight - (line.Y + line.Height) * scaleY;
            if (WidthAt(mapped, fontSize) <= available)
            {
                EmitInvisible(ops, x, y, fontSize, mapped);
            }
            else
            {
                // Still too wide at the minimum size: stack segments below.
                // Every character is emitted exactly once (P0-2).
                var step = PdfLayoutMath.StackStep(fontSize);
                float segmentWidth = 0f;
                var segment = new StringBuilder();
                var segmentStart = 0;
                var i = 0;
                while (i < text.Length)
                {
                    var (cp, chars) = CodePointAt(text, i);
                    var cpWidth = CodePointWidthAt(cp, fontSize);
                    if (segmentWidth + cpWidth > available && segment.Length > 0)
                    {
                        EmitInvisible(ops, x, MathF.Max(y, 2f), fontSize,
                            new MappedText { SourceText = text[segmentStart..i], Hex = segment.ToString(), Width1000 = segmentWidth * 1000f / fontSize });
                        y -= step;
                        segment.Clear();
                        segmentWidth = 0f;
                        segmentStart = i;
                    }
                    segment.Append(GlyphHexFor(cp).hex);
                    segmentWidth += cpWidth;
                    i += chars;
                }
                if (segment.Length > 0)
                {
                    EmitInvisible(ops, x, MathF.Max(y, 2f), fontSize,
                        new MappedText { SourceText = text[segmentStart..], Hex = segment.ToString(), Width1000 = segmentWidth * 1000f / fontSize });
                }
            }
        }

        _pages.Add(new PageModel
        {
            IsImage = true,
            Jpeg = jpeg,
            ImageWidth = imageWidth,
            ImageHeight = imageHeight,
            ContentOps = ops.ToString()
        });
    }

    /// <summary>Adds reflowed, visible text page(s). Overflow continues on
    /// additional pages; long words hard-break — no character is lost (P0-2).
    /// A text-less page still emits one (empty) page so page numbering is
    /// preserved (P0-5).</summary>
    public void AddTextPage(string pageText)
    {
        var paragraphs = TextSegmenter.SplitParagraphs(pageText);
        var maxW = PdfLayoutMath.PageWidth - 2 * Margin;

        var ops = new StringBuilder();
        var y = PdfLayoutMath.PageHeight - Margin;

        void EndPage()
        {
            _pages.Add(new PageModel { IsImage = false, ContentOps = ops.ToString() });
        }

        foreach (var paragraph in paragraphs)
        {
            var pieces = paragraph.Split(' ', StringSplitOptions.RemoveEmptyEntries)
                .Select(Map).ToList();
            var space = Map(" ");
            var spaceWidth = WidthAt(space, BodyFontSize);

            var lineHex = new List<string>();
            var lineWidth = 0f;

            void FlushLine()
            {
                if (lineHex.Count == 0) return;
                if (y < Margin)
                {
                    EndPage();
                    ops = new StringBuilder();
                    y = PdfLayoutMath.PageHeight - Margin;
                }
                ops.Append("BT /F1 ").Append(Fmt(BodyFontSize)).Append(" Tf ")
                   .Append(Fmt(Margin)).Append(' ').Append(Fmt(y)).Append(" Td <")
                   .Append(string.Concat(lineHex)).Append("> Tj ET\n");
                y -= BodyLineHeight;
                lineHex.Clear();
                lineWidth = 0f;
            }

            foreach (var piece in pieces)
            {
                var pieceWidth = WidthAt(piece, BodyFontSize);
                if (pieceWidth > maxW)
                {
                    // A word longer than a whole line: hard-break it.
                    FlushLine();
                    var i = 0;
                    while (i < piece.SourceText.Length)
                    {
                        var segHex = new StringBuilder();
                        float segWidth = 0f;
                        var j = i;
                        while (j < piece.SourceText.Length)
                        {
                            var (cp, chars) = CodePointAt(piece.SourceText, j);
                            var cw = CodePointWidthAt(cp, BodyFontSize);
                            if (segWidth + cw > maxW && segHex.Length > 0) break;
                            segHex.Append(GlyphHexFor(cp).hex);
                            segWidth += cw;
                            j += chars;
                        }
                        if (j == i) j = i + 1; // always advance at least one character
                        lineHex.Add(segHex.ToString());
                        lineWidth = segWidth;
                        FlushLine();
                        i = j;
                    }
                    continue;
                }
                var addition = lineHex.Count == 0
                    ? pieceWidth
                    : lineWidth + spaceWidth + pieceWidth;
                if (addition > maxW && lineHex.Count > 0)
                {
                    FlushLine();
                    addition = pieceWidth;
                }
                if (lineHex.Count > 0)
                {
                    lineHex.Add(space.Hex);
                    lineWidth += spaceWidth;
                }
                lineHex.Add(piece.Hex);
                lineWidth = addition;
            }
            FlushLine();
            y -= BodyLineHeight / 2f; // paragraph spacing
        }

        // Always emit at least one page, even for empty input (P0-5).
        EndPage();
    }

    // ------------------------------------------------------- positioned pages
    // Used by the regression-fixture generator (TA-001A §1) to build PDFs
    // with exact layout: multi-column pages, tables, slide decks, and a
    // deliberately broken text layer for the OCR-fallback tests.

    public sealed record PositionedRun(string Text, float X, float YTop, float FontSize);

    /// <summary>Measured advance width of text at a font size, in points.</summary>
    public float MeasureText(string text, float fontSize)
    {
        var mapped = Map(text);
        return WidthAt(mapped, fontSize);
    }

    /// <summary>Draws each run at its exact position on ONE page. No wrapping,
    /// no margins — the fixture controls the geometry.</summary>
    public void AddPositionedTextPage(IReadOnlyList<PositionedRun> runs, bool corruptToUnicode = false)
    {
        if (corruptToUnicode) _corruptToUnicode = true;
        var ops = new StringBuilder();
        foreach (var run in runs)
        {
            var mapped = Map(run.Text);
            var baselineY = PdfLayoutMath.PageHeight - run.YTop - run.FontSize * 0.8f;
            ops.Append("BT /F1 ").Append(Fmt(run.FontSize)).Append(" Tf ")
               .Append(Fmt(run.X)).Append(' ').Append(Fmt(baselineY)).Append(" Td <")
               .Append(mapped.Hex).Append("> Tj ET\n");
        }
        _pages.Add(new PageModel { IsImage = false, ContentOps = ops.ToString() });
    }

    private void EmitInvisible(StringBuilder ops, float x, float y, float fontSize, MappedText mapped)
    {
        ops.Append("BT 3 Tr /F1 ").Append(Fmt(fontSize)).Append(" Tf ")
           .Append(Fmt(x)).Append(' ').Append(Fmt(y)).Append(" Td <")
           .Append(mapped.Hex).Append("> Tj ET\n");
    }

    // ------------------------------------------------------------------ serialization

    /// <summary>Serializes the PDF and returns its bytes.</summary>
    public byte[] Build()
    {
        if (_pages.Count == 0) throw new InvalidOperationException("No pages were added.");

        // Fixed object numbers: 1 catalog, 2 pages, 3 Type0, 4 CID, 5 FD, 6 File2, 7 ToUnicode.
        const int catalogNumber = 1, pagesNumber = 2, type0Number = 3, cidNumber = 4,
            fdNumber = 5, file2Number = 6, toUnicodeNumber = 7;

        // Per-page object numbers after the font cluster.
        var pageNumbers = new List<int>();
        var contentNumbers = new List<int>();
        var imageNumbers = new List<int?>();
        var next = toUnicodeNumber + 1;
        foreach (var page in _pages)
        {
            pageNumbers.Add(next++);
            contentNumbers.Add(next++);
            imageNumbers.Add(page.IsImage ? next++ : null);
        }

        var objects = new List<byte[]>(new byte[next - 1][]);

        // ---- font cluster -------------------------------------------------
        // /W entries use the (cFirst cLast w) range form — the (c w) single
        // form is legal per the spec but some parsers (incl. PdfPig's
        // CidFontFactory) only implement the range form.
        var wEntries = new StringBuilder();
        foreach (var (cp, gid) in _usedCodePoints)
        {
            var width = _font.TryGetGlyph(cp, out _, out var w) ? w : 500f;
            wEntries.Append(gid).Append(' ').Append(gid).Append(' ').Append(Fmt(width)).Append(' ');
        }

        objects[catalogNumber - 1] = Ascii("<< /Type /Catalog /Pages 2 0 R >>");
        objects[pagesNumber - 1] = Ascii(
            "<< /Type /Pages /Kids [ " + string.Join(" ", pageNumbers.Select(n => $"{n} 0 R")) +
            $" ] /Count {pageNumbers.Count} >>");
        objects[type0Number - 1] = Ascii(
            "<< /Type /Font /Subtype /Type0 /BaseFont /DejaVuSans /Encoding /Identity-H " +
            $"/DescendantFonts [ {cidNumber} 0 R ] /ToUnicode {toUnicodeNumber} 0 R >>");
        objects[cidNumber - 1] = Ascii(
            "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /DejaVuSans " +
            "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
            $"/FontDescriptor {fdNumber} 0 R /DW 600 /CIDToGIDMap /Identity /W [ {wEntries}] >>");
        objects[fdNumber - 1] = Ascii(
            "<< /Type /FontDescriptor /FontName /DejaVuSans /Flags 4 " +
            $"/FontBBox [ {Fmt(_font.BBoxMinX1000)} {Fmt(_font.BBoxMinY1000)} {Fmt(_font.BBoxMaxX1000)} {Fmt(_font.BBoxMaxY1000)} ] " +
            $"/ItalicAngle 0 /Ascent {Fmt(_font.Ascent1000)} /Descent {Fmt(_font.Descent1000)} " +
            $"/CapHeight {Fmt(_font.Ascent1000)} /StemV 80 /FontFile2 {file2Number} 0 R >>");
        var ttf = _font.FontBytes;
        objects[file2Number - 1] = Ascii($"<< /Length {ttf.Length} /Length1 {ttf.Length} >>\nstream\n")
            .Concat(ttf)
            .Concat(Ascii("\nendstream"))
            .ToArray();
        objects[toUnicodeNumber - 1] = BuildToUnicodeStream();

        // ---- pages --------------------------------------------------------
        for (var i = 0; i < _pages.Count; i++)
        {
            var page = _pages[i];
            var resources = $"<< /Font << /F1 {type0Number} 0 R >> " +
                (page.IsImage ? $"/XObject << /Im0 {imageNumbers[i]} 0 R >> " : "") + ">>";
            objects[pageNumbers[i] - 1] = Ascii(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " +
                $"{Fmt(PdfLayoutMath.PageWidth)} {Fmt(PdfLayoutMath.PageHeight)}] " +
                $"/Contents {contentNumbers[i]} 0 R /Resources {resources} >>");
            var content = Encoding.Latin1.GetBytes(page.ContentOps);
            objects[contentNumbers[i] - 1] = Ascii($"<< /Length {content.Length} >>\nstream\n")
                .Concat(content)
                .Concat(Ascii("\nendstream"))
                .ToArray();
            if (page.IsImage && imageNumbers[i] is { } imageNumber)
            {
                var jpeg = page.Jpeg!;
                objects[imageNumber - 1] = Ascii(
                    $"<< /Type /XObject /Subtype /Image /Width {page.ImageWidth} /Height {page.ImageHeight} " +
                    $"/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length {jpeg.Length} >>\nstream\n")
                    .Concat(jpeg)
                    .Concat(Ascii("\nendstream"))
                    .ToArray();
            }
        }

        // ---- file ----------------------------------------------------------
        using var output = new MemoryStream();
        output.Write("%PDF-1.7\n%\u00E2\u00E3\u00CF\u00D3\n"u8);
        var offsets = new long[objects.Count + 1];
        for (var number = 1; number <= objects.Count; number++)
        {
            offsets[number] = output.Position;
            output.Write(Ascii($"{number} 0 obj\n"));
            output.Write(objects[number - 1]);
            output.Write(Ascii("\nendobj\n"));
        }
        var xrefOffset = output.Position;
        var xref = new StringBuilder();
        xref.Append($"xref\n0 {objects.Count + 1}\n0000000000 65535 f \n");
        for (var number = 1; number <= objects.Count; number++)
            xref.Append($"{offsets[number]:D10} 00000 n \n");
        xref.Append($"trailer\n<< /Size {objects.Count + 1} /Root 1 0 R >>\nstartxref\n{xrefOffset}\n%%EOF\n");
        output.Write(Ascii(xref.ToString()));
        return output.ToArray();
    }

    /// <summary>Fixture mode: every glyph is mapped to a private-use codepoint,
    /// simulating a PDF whose ToUnicode map is broken (TA-001A §1: unreliable
    /// text layers must be detected and re-read with OCR, never read aloud).</summary>
    private bool _corruptToUnicode;

    private byte[] BuildToUnicodeStream()
    {
        var sb = new StringBuilder();
        sb.Append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n");
        sb.Append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n");
        sb.Append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n");
        sb.Append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n");
        var entries = _usedCodePoints.Select(kv => (gid: kv.Value, cp: kv.Key)).ToList();
        for (var i = 0; i < entries.Count; i += 100)
        {
            var chunk = entries.Skip(i).Take(100).ToList();
            sb.Append($"{chunk.Count} beginbfchar\n");
            foreach (var (gid, cp) in chunk)
            {
                var target = _corruptToUnicode ? 0xE000 + (cp & 0x0FFF) : cp;
                sb.Append($"<{gid:X4}> <{Utf16BEHex(target)}>\n");
            }
            sb.Append("endbfchar\n");
        }
        sb.Append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n");
        var bytes = Ascii(sb.ToString());
        return Ascii($"<< /Length {bytes.Length} >>\nstream\n")
            .Concat(bytes)
            .Concat(Ascii("\nendstream"))
            .ToArray();
    }

    private static string Utf16BEHex(int codePoint)
    {
        if (codePoint <= 0xFFFF) return codePoint.ToString("X4");
        var v = codePoint - 0x10000;
        var high = 0xD800 + (v >> 10);
        var low = 0xDC00 + (v & 0x3FF);
        return high.ToString("X4") + low.ToString("X4");
    }

    private static byte[] Ascii(string s) => Encoding.ASCII.GetBytes(s);

    private static string Fmt(float value) =>
        value == MathF.Floor(value)
            ? ((int)value).ToString()
            : value.ToString("0.##", System.Globalization.CultureInfo.InvariantCulture);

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
