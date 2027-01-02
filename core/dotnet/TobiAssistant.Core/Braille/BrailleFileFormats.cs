using System.Globalization;
using System.Text;

namespace TobiAssistant.Core.Braille;

/// <summary>
/// Braille file formats (TA-004): BRF (Braille ASCII, the embosser/print
/// exchange format) and PEF 1.0 (Portable Embosser Format, XML — a DAISY
/// standard: root <c>pef</c> version <c>2008-1</c>, namespace
/// <c>http://www.daisy.org/ns/2008/pef</c>, rows holding Unicode Braille
/// Pattern characters). Both are produced from the platform-neutral cell
/// stream so Windows and Android write identical files.
/// </summary>
public static class BrailleFileFormats
{
    public const string PefNamespace = "http://www.daisy.org/ns/2008/pef";
    public const int DefaultCellsPerLine = 40;
    public const int DefaultLinesPerPage = 25;

    // Braille ASCII (BRF), not NABCC computer Braille: uppercase ASCII letters
    // represent six-dot cells, and no dot 7/8 can be encoded without loss.
    private static readonly int[] BrfMasks =
    {
        0x00,0x2E,0x10,0x3C,0x2B,0x29,0x2F,0x04,0x37,0x3E,0x21,0x2C,0x20,0x24,0x28,0x0C,
        0x34,0x02,0x06,0x12,0x32,0x22,0x16,0x36,0x26,0x14,0x31,0x30,0x23,0x3F,0x1C,0x39,
        0x08,0x01,0x03,0x09,0x19,0x11,0x0B,0x1B,0x13,0x0A,0x1A,0x05,0x07,0x0D,0x1D,0x15,
        0x0F,0x1F,0x17,0x0E,0x1E,0x25,0x27,0x3A,0x2D,0x3D,0x35,0x2A,0x33,0x3B,0x18,0x38
    };
    private static char EncodeBrf(char cell)
    {
        var index = Array.IndexOf(BrfMasks, BrailleTranslator.FromUnicode(cell));
        if (index < 0) throw new ArgumentException("BRF supports six-dot Braille only. Use PEF for eight-dot cells.");
        return (char)(32 + index);
    }

    /// <summary>Splits the cell stream into lines of at most <paramref name="cellsPerLine"/> cells,
    /// breaking at the last blank cell of a line or at a paragraph start.</summary>
    public static IReadOnlyList<string> Lines(BrailleTranslation translation, int cellsPerLine = DefaultCellsPerLine)
    {
        if (cellsPerLine is < 8 or > 200) throw new ArgumentOutOfRangeException(nameof(cellsPerLine));
        var lines = new List<string>();
        var line = new StringBuilder(cellsPerLine + 4);
        var lastSpaceInLine = -1;
        foreach (var c in translation.Unicode)
        {
            if (c == '\n')
            {
                lines.Add(line.ToString());
                line.Clear();
                lastSpaceInLine = -1;
                continue;
            }
            if (line.Length >= cellsPerLine)
            {
                // wrap: move the tail after the last blank cell to a new line
                if (lastSpaceInLine >= 0)
                {
                    var head = line.ToString(0, lastSpaceInLine);
                    var tail = line.ToString(lastSpaceInLine + 1, line.Length - lastSpaceInLine - 1);
                    lines.Add(head);
                    line.Clear().Append(tail).Append(c);
                }
                else
                {
                    lines.Add(line.ToString());
                    line.Clear().Append(c);
                }
                lastSpaceInLine = -1;
                continue;
            }
            if (c == BrailleTranslator.ToUnicode(0)) lastSpaceInLine = line.Length;
            line.Append(c);
        }
        if (line.Length > 0 || lines.Count == 0) lines.Add(line.ToString());
        return lines;
    }

    /// <summary>BRF: each cell becomes the ASCII character with the same dot pattern (Braille ASCII),
    /// lines end with CRLF and pages are separated by a form feed.</summary>
    public static string ToBrf(BrailleTranslation translation, int cellsPerLine = DefaultCellsPerLine, int linesPerPage = DefaultLinesPerPage)
    {
        if (linesPerPage is < 1 or > 200) throw new ArgumentOutOfRangeException(nameof(linesPerPage));
        var sb = new StringBuilder();
        var lines = Lines(translation, cellsPerLine);
        for (var p = 0; p * linesPerPage < lines.Count; p++)
        {
            for (var l = 0; l < linesPerPage; l++)
            {
                var idx = p * linesPerPage + l;
                if (idx < lines.Count)
                {
                    foreach (var c in lines[idx])
                        sb.Append(EncodeBrf(c));
                }
                sb.Append("\r\n");
            }
            sb.Append('\f');
        }
        return sb.ToString();
    }

    /// <summary>Reads a BRF file (Braille ASCII) back into a cell stream labelled as UEB Grade 1.</summary>
    public static BrailleTranslation FromBrf(string brf, BrailleMode mode = BrailleMode.UebGrade1)
    {
        var cells = new List<int>(brf.Length);
        var paragraphStarts = new List<int> { 0 };
        var unmapped = new List<char>();

        for (var i = 0; i < brf.Length; i++)
        {
            var c = brf[i];
            if (c == '\r' || c == '\f') continue;
            if (c == '\n') { paragraphStarts.Add(cells.Count); continue; }
            var upper = char.ToUpperInvariant(c);
            if (upper is >= ' ' and <= '_') cells.Add(BrfMasks[upper - 32]);
            else unmapped.Add(c);
        }
        var sb = new StringBuilder(cells.Count + paragraphStarts.Count);
        var breaks = new Queue<int>(paragraphStarts.Skip(1));
        for (var k = 0; k < cells.Count; k++)
        {
            if (breaks.Count > 0 && breaks.Peek() == k) { sb.Append('\n'); breaks.Dequeue(); }
            sb.Append(BrailleTranslator.ToUnicode(cells[k]));
        }
        return new BrailleTranslation { Cells = cells, Unicode = sb.ToString(), Unmapped = unmapped.Distinct().ToList(), ParagraphStarts = paragraphStarts };
    }

    /// <summary>PEF 1.0 (Portable Embosser Format). Rows hold Unicode Braille Pattern characters.</summary>
    public static string ToPef(string title, BrailleTranslation translation, string identifier,
        int cols = DefaultCellsPerLine, int rows = DefaultLinesPerPage, string language = "en")
    {
        if (rows is < 1 or > 200) throw new ArgumentOutOfRangeException(nameof(rows));
        var lines = Lines(translation, cols);
        var sb = new StringBuilder();
        sb.Append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n");
        sb.Append("<pef version=\"2008-1\" xmlns=\"").Append(PefNamespace).Append("\">\r\n");
        sb.Append("  <head>\r\n    <meta xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\r\n");
        sb.Append("      <dc:title>").Append(Escape(title)).Append("</dc:title>\r\n");
        sb.Append("      <dc:language>").Append(Escape(language)).Append("</dc:language>\r\n");
        sb.Append("      <dc:format>application/x-pef+xml</dc:format>\r\n");
        sb.Append("      <dc:identifier>").Append(Escape(identifier)).Append("</dc:identifier>\r\n");
        sb.Append("    </meta>\r\n  </head>\r\n  <body>\r\n    <volume cols=\"").Append(cols).Append("\" rows=\"").Append(rows).Append("\" rowgap=\"0\" duplex=\"true\">\r\n      <section>\r\n");
        for (var p = 0; p * rows < lines.Count; p++)
        {
            sb.Append("        <page>\r\n");
            for (var l = 0; l < rows; l++)
            {
                var idx = p * rows + l;
                sb.Append("          <row>").Append(idx < lines.Count ? lines[idx] : "").Append("</row>\r\n");
            }
            sb.Append("        </page>\r\n");
        }
        sb.Append("      </section>\r\n    </volume>\r\n  </body>\r\n</pef>\r\n");
        return sb.ToString();
    }

    private static string Escape(string s) => s
        .Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace("\"", "&quot;");
}
