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

    /// <summary>Splits the cell stream into lines of at most <paramref name="cellsPerLine"/> cells,
    /// breaking at the last blank cell of a line or at a paragraph start.</summary>
    public static IReadOnlyList<string> Lines(BrailleTranslation translation, int cellsPerLine = DefaultCellsPerLine)
    {
        if (cellsPerLine < 8) cellsPerLine = 8;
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
                        sb.Append(BrailleTranslator.ToBrailleAscii(BrailleTranslator.FromUnicode(c)));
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
        var reverse = new Dictionary<char, int[]>();
        foreach (var (ch, seq) in BrailleTables.Computer8Dot) reverse[ch] = seq;
        for (var i = 0; i < brf.Length; i++)
        {
            var c = brf[i];
            if (c == '\r' || c == '\f') continue;
            if (c == '\n') { paragraphStarts.Add(cells.Count); continue; }
            if (reverse.TryGetValue(c, out var seq)) cells.AddRange(seq);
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
        var sb = new StringBuilder();
        sb.Append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n");
        sb.Append("<pef version=\"2008-1\" xmlns=\"").Append(PefNamespace).Append("\">\r\n");
        sb.Append("  <head>\r\n    <meta xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\r\n");
        sb.Append("      <dc:title>").Append(Escape(title)).Append("</dc:title>\r\n");
        sb.Append("      <dc:language>").Append(Escape(language)).Append("</dc:language>\r\n");
        sb.Append("      <dc:format>application/x-pef+xml</dc:format>\r\n");
        sb.Append("      <dc:identifier>").Append(Escape(identifier)).Append("</dc:identifier>\r\n");
        sb.Append("    </meta>\r\n  </head>\r\n  <body>\r\n    <volume cols=\"").Append(cols).Append("\" rows=\"").Append(rows).Append("\" rowgap=\"0\" duplex=\"true\">\r\n      <section>\r\n");
        var lines = Lines(translation, cols);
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
