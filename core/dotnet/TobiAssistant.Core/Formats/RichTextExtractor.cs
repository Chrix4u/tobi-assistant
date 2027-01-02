using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;

namespace TobiAssistant.Core.Formats;

/// <summary>One extracted paragraph / heading / list item.</summary>
public sealed record ExtractedBlock(BlockKind Kind, string Text);

/// <summary>One reading unit: a page of a Word/HTML/EPUB file, a spreadsheet sheet or a slide.</summary>
public sealed record ExtractedPage(string Title, IReadOnlyList<ExtractedBlock> Blocks);

public sealed record ExtractedDocument(string Title, IReadOnlyList<ExtractedPage> Pages, IReadOnlyList<string> Warnings, string Format);

/// <summary>
/// TA-008 "Learn" formats: text extraction for DOCX, XLSX, PPTX, HTML, EPUB
/// and plain text. Pure managed code, no external library: Office and EPUB
/// files are ZIP + XML, scanned with a small tolerant XML reader that only
/// looks at element names and text, so nothing is executed and malformed
/// files are reported, never crash. Headings, list items and table rows keep
/// their role so the reader can announce them. The Kotlin twin
/// (domain/formats/RichTextExtractor.kt) produces the same blocks from the
/// same fixtures.
/// </summary>
public static class RichTextExtractor
{
    public static readonly string[] Extensions = { ".docx", ".xlsx", ".pptx", ".html", ".htm", ".epub", ".txt", ".md" };

    /// <summary>Blocks per reading page for flowing text.</summary>
    public const int BlocksPerPage = 60;

    public static bool IsSupported(string fileName) =>
        Extensions.Contains(Path.GetExtension(fileName ?? "").ToLowerInvariant());

    public static ExtractedDocument Extract(string fileName, byte[] bytes)
    {
        var ext = Path.GetExtension(fileName ?? "").ToLowerInvariant();
        var title = Path.GetFileNameWithoutExtension(fileName) ?? "Document";
        try
        {
            return ext switch
            {
                ".docx" or ".xlsx" or ".pptx" or ".epub" => FromZip(ext, title, bytes),
                ".html" or ".htm" => new ExtractedDocument(TitleFromHtml(bytes) ?? title, Paginate(HtmlBlocks(bytes)), Array.Empty<string>(), "html"),
                ".txt" or ".md" => PlainText(title, bytes),
                _ => new ExtractedDocument(title, Array.Empty<ExtractedPage>(), new[] { "Unsupported file type." }, ext.TrimStart('.'))
            };
        }
        catch (Exception e) when (e is InvalidDataException or IOException or NotSupportedException or System.Xml.XmlException)
        {
            return new ExtractedDocument(title, Array.Empty<ExtractedPage>(), new[] { "The file could not be read: " + e.Message }, ext.TrimStart('.'));
        }
    }

    // ------------------------------------------------------------------ zip

    private static ExtractedDocument FromZip(string ext, string title, byte[] bytes)
    {
        using var zip = new ZipArchive(new MemoryStream(bytes), ZipArchiveMode.Read, leaveOpen: false);
        if (zip.Entries.Count == 0) throw new InvalidDataException("The file is empty or not a valid Office/EPUB file.");
        return ext switch
        {
            ".docx" => Docx(zip, title),
            ".xlsx" => Xlsx(zip, title),
            ".pptx" => Pptx(zip, title),
            _ => Epub(zip, title)
        };
    }

    private static int NumberIn(string name)
    {
        var digits = new string(name.Where(c => c is >= '0' and <= '9').ToArray());
        return int.TryParse(digits, out var n) ? n : int.MaxValue;
    }

    private static ZipArchiveEntry? Find(ZipArchive zip, string name) =>
        zip.GetEntry(name) ?? zip.Entries.FirstOrDefault(e => e.FullName.Equals(name, StringComparison.OrdinalIgnoreCase));

    private static string? ReadText(ZipArchive zip, string name)
    {
        var entry = Find(zip, name);
        if (entry == null) return null;
        using var reader = new StreamReader(entry.Open(), Encoding.UTF8, true);
        return reader.ReadToEnd();
    }

    private static byte[] ReadBytes(ZipArchive zip, string name)
    {
        var entry = Find(zip, name);
        if (entry == null) return Array.Empty<byte>();
        using var ms = new MemoryStream();
        entry.Open().CopyTo(ms);
        return ms.ToArray();
    }

    private static string? ReadText(ZipArchiveEntry entry)
    {
        using var reader = new StreamReader(entry.Open(), Encoding.UTF8, true);
        return reader.ReadToEnd();
    }

    // ------------------------------------------------------------------ DOCX

    private static ExtractedDocument Docx(ZipArchive zip, string title)
    {
        var xml = ReadText(zip, "word/document.xml") ?? throw new InvalidDataException("Not a Word document (word/document.xml is missing).");
        var blocks = new List<ExtractedBlock>();
        var para = new StringBuilder();
        var cell = new StringBuilder();
        var rowCells = new List<string>();
        var kind = BlockKind.Paragraph;
        var styleName = "";
        var inCell = false;
        var inRow = false;

        void FlushPara()
        {
            var text = Clean(para);
            if (inCell)
            {
                if (text.Length > 0) { if (cell.Length > 0) cell.Append('\n'); cell.Append(text); }
            }
            else if (text.Length > 0) blocks.Add(new ExtractedBlock(kind, text));
            para.Clear(); kind = BlockKind.Paragraph; styleName = "";
        }

        foreach (var (evt, name, value, owner) in XmlScan(xml))
        {
            var local = Local(name);
            switch (evt)
            {
                case XmlEvent.Start:
                    switch (local)
                    {
                        case "p": para.Clear(); kind = BlockKind.Paragraph; styleName = ""; break;
                        case "numpr": kind = BlockKind.ListItem; break;
                        case "tab": para.Append('\t'); break;
                        case "br" or "cr": para.Append('\n'); break;
                        case "tr": inRow = true; rowCells.Clear(); break;
                        case "tc": inCell = true; cell.Clear(); break;
                    }
                    break;
                case XmlEvent.Attr:
                    // <w:pStyle w:val="Heading1"/> — only the style element's own value names a style
                    if (Local(owner) == "pstyle" && Local(name) == "val" && value != null)
                    {
                        styleName = value.ToLowerInvariant();
                        if (styleName == "title") { kind = BlockKind.Heading; }
                        else if (styleName.StartsWith("heading") && styleName.Length <= 9 && char.IsDigit(styleName[^1])) kind = BlockKind.Heading;
                        else if (styleName is "subtitle") kind = BlockKind.Heading;
                    }
                    break;
                case XmlEvent.Text:
                    if (Local(owner) == "t") para.Append(value);
                    break;
                case XmlEvent.End:
                    switch (local)
                    {
                        case "p": FlushPara(); break;
                        case "tc": inCell = false; rowCells.Add(Clean(cell)); cell.Clear(); break;
                        case "tr":
                            inRow = false;
                            var row = string.Join(" | ", rowCells.Where(c => c.Length > 0));
                            if (row.Length > 0) blocks.Add(new ExtractedBlock(BlockKind.ListItem, row));
                            break;
                    }
                    break;
            }
        }
        _ = inRow;
        var warnings = blocks.Count == 0 ? new[] { "No text was found in the document; it may consist of images only." } : Array.Empty<string>();
        return new ExtractedDocument(title, Paginate(blocks), warnings, "docx");
    }

    // ------------------------------------------------------------------ XLSX

    private static ExtractedDocument Xlsx(ZipArchive zip, string title)
    {
        var shared = new List<string>();
        var sharedXml = ReadText(zip, "xl/sharedStrings.xml");
        if (sharedXml != null)
        {
            var current = new StringBuilder();
            foreach (var (evt, name, value, owner) in XmlScan(sharedXml))
            {
                if (evt == XmlEvent.Text && Local(owner) == "t") current.Append(value);
                else if (evt == XmlEvent.End && Local(name) == "si") { shared.Add(current.ToString()); current.Clear(); }
            }
        }
        var sheetNames = new List<string>();
        var workbook = ReadText(zip, "xl/workbook.xml");
        if (workbook != null)
            foreach (var (evt, name, value, owner) in XmlScan(workbook))
                if (evt == XmlEvent.Attr && Local(name) == "name" && Local(owner) == "sheet" && value != null) sheetNames.Add(value);

        var sheets = zip.Entries
            .Where(e => e.FullName.StartsWith("xl/worksheets/sheet", StringComparison.OrdinalIgnoreCase) && e.FullName.EndsWith(".xml", StringComparison.OrdinalIgnoreCase))
            .OrderBy(e => NumberIn(e.FullName))
            .ToList();
        if (sheets.Count == 0) return new ExtractedDocument(title, Array.Empty<ExtractedPage>(), new[] { "No worksheets were found." }, "xlsx");

        var pages = new List<ExtractedPage>();
        var warnings = new List<string>();
        for (var s = 0; s < sheets.Count; s++)
        {
            var xml = ReadText(sheets[s]) ?? "";
            var blocks = new List<ExtractedBlock>();
            var rowValues = new List<string>();
            var cellType = "";
            var cellText = new StringBuilder();
            var inValue = false;
            foreach (var (evt, name, value, owner) in XmlScan(xml))
            {
                var local = Local(name);
                switch (evt)
                {
                    case XmlEvent.Start:
                        if (local == "c") { cellType = ""; cellText.Clear(); }
                        else if (local == "v" || local == "t") inValue = true;
                        break;
                    case XmlEvent.Attr:
                        if (local == "t" && Local(owner) == "c") cellType = value ?? "";
                        break;
                    case XmlEvent.Text when inValue || Local(owner) is "v" or "t":
                        cellText.Append(value);
                        break;
                    case XmlEvent.End:
                        if (local == "v" || local == "t") inValue = false;
                        else if (local == "c")
                        {
                            var raw = cellText.ToString();
                            var cell = cellType == "s" && int.TryParse(raw, out var idx) && idx >= 0 && idx < shared.Count ? shared[idx] : raw;
                            rowValues.Add(cell.Trim());
                        }
                        else if (local == "row")
                        {
                            if (rowValues.Any(v => v.Length > 0))
                                blocks.Add(new ExtractedBlock(BlockKind.ListItem, string.Join(" | ", rowValues.Where(v => v.Length > 0))));
                            rowValues.Clear();
                        }
                        break;
                }
            }
            var sheetName = s < sheetNames.Count ? sheetNames[s] : $"Sheet {s + 1}";
            if (blocks.Count == 0) warnings.Add($"Sheet \"{sheetName}\" has no values.");
            var pageBlocks = new List<ExtractedBlock> { new(BlockKind.Heading, "Sheet: " + sheetName) };
            pageBlocks.AddRange(blocks);
            pages.Add(new ExtractedPage(sheetName, pageBlocks));
        }
        return new ExtractedDocument(title, pages, warnings, "xlsx");
    }

    // ------------------------------------------------------------------ PPTX

    private static ExtractedDocument Pptx(ZipArchive zip, string title)
    {
        var slides = zip.Entries
            .Where(e => e.FullName.StartsWith("ppt/slides/slide", StringComparison.OrdinalIgnoreCase) && e.FullName.EndsWith(".xml", StringComparison.OrdinalIgnoreCase))
            .OrderBy(e => NumberIn(e.FullName))
            .ToList();
        if (slides.Count == 0) return new ExtractedDocument(title, Array.Empty<ExtractedPage>(), new[] { "No slides were found." }, "pptx");
        var pages = new List<ExtractedPage>();
        var warnings = new List<string>();
        for (var i = 0; i < slides.Count; i++)
        {
            var xml = ReadText(slides[i]) ?? "";
            var blocks = new List<ExtractedBlock>();
            var para = new StringBuilder();
            var first = true;
            foreach (var (evt, name, value, owner) in XmlScan(xml))
            {
                if (evt == XmlEvent.Text && Local(owner) == "t") para.Append(value);
                else if (evt == XmlEvent.End && Local(name) == "p")
                {
                    var text = Clean(para);
                    if (text.Length > 0) { blocks.Add(new ExtractedBlock(first ? BlockKind.Heading : BlockKind.Paragraph, text)); first = false; }
                    para.Clear();
                }
            }
            if (blocks.Count == 0) warnings.Add($"Slide {i + 1} has no text (it may be a picture).");
            pages.Add(new ExtractedPage($"Slide {i + 1}", blocks));
        }
        return new ExtractedDocument(title, pages, warnings, "pptx");
    }

    // ------------------------------------------------------------------ EPUB

    private static ExtractedDocument Epub(ZipArchive zip, string title)
    {
        var container = ReadText(zip, "META-INF/container.xml") ?? throw new InvalidDataException("Not an EPUB (META-INF/container.xml is missing).");
        var opfPath = FirstAttr(container, "rootfile", "full-path") ?? throw new InvalidDataException("The EPUB container has no root file.");
        var opf = ReadText(zip, opfPath) ?? throw new InvalidDataException("The EPUB package file is missing.");
        var opfDir = opfPath.Contains('/') ? opfPath[..(opfPath.LastIndexOf('/') + 1)] : "";

        var manifest = new Dictionary<string, string>();
        var spine = new List<string>();
        var bookTitle = FirstElementText(opf, "title") ?? title;
        var currentId = "";
        var currentHref = "";
        foreach (var (evt, name, value, owner) in XmlScan(opf))
        {
            var local = Local(name);
            if (evt == XmlEvent.Attr && Local(owner) == "item")
            {
                if (local == "id") currentId = value ?? "";
                else if (local == "href") currentHref = value ?? "";
            }
            else if (evt == XmlEvent.End && local == "item")
            {
                if (currentId.Length > 0 && currentHref.Length > 0) manifest[currentId] = currentHref;
                currentId = ""; currentHref = "";
            }
            else if (evt == XmlEvent.Attr && local == "idref" && value != null) spine.Add(value);
        }

        var pages = new List<ExtractedPage>();
        var warnings = new List<string>();
        foreach (var idref in spine)
        {
            if (!manifest.TryGetValue(idref, out var href)) { warnings.Add("A chapter listed in the book was not found."); continue; }
            var bytes = ReadBytes(zip, Resolve(opfDir, href));
            if (bytes.Length == 0) { warnings.Add($"Chapter \"{href}\" is missing."); continue; }
            var chapterTitle = TitleFromHtml(bytes) ?? Path.GetFileNameWithoutExtension(href.Split('#')[0]);
            var blocks = HtmlBlocks(bytes);
            if (blocks.Count == 0) { warnings.Add($"Chapter \"{chapterTitle}\" has no readable text."); continue; }
            var withTitle = new List<ExtractedBlock>();
            if (!string.Equals(blocks[0].Text, chapterTitle, StringComparison.OrdinalIgnoreCase) || blocks[0].Kind != BlockKind.Heading)
                withTitle.Add(new ExtractedBlock(BlockKind.Heading, chapterTitle));
            withTitle.AddRange(blocks);
            pages.Add(new ExtractedPage(chapterTitle, withTitle));
        }
        if (pages.Count == 0 && warnings.Count == 0) warnings.Add("No readable chapters were found.");
        return new ExtractedDocument(bookTitle, pages, warnings, "epub");
    }

    private static string? FirstAttr(string xml, string element, string attr)
    {
        foreach (var (evt, name, value, owner) in XmlScan(xml))
            if (evt == XmlEvent.Attr && Local(owner) == element && Local(name) == attr && value != null) return value;
        return null;
    }

    private static string? FirstElementText(string xml, string element)
    {
        var inside = false;
        var sb = new StringBuilder();
        foreach (var (evt, name, value, _) in XmlScan(xml))
        {
            if (evt == XmlEvent.Start && Local(name) == element) inside = true;
            else if (evt == XmlEvent.End && Local(name) == element) { if (inside && sb.Length > 0) return sb.ToString(); inside = false; }
            else if (evt == XmlEvent.Text && inside) sb.Append(value);
        }
        return null;
    }

    private static string Resolve(string baseDir, string href)
    {
        href = href.Split('#')[0];
        var parts = new List<string>();
        foreach (var seg in (baseDir + href).Split('/'))
        {
            if (seg.Length == 0 || seg == ".") continue;
            if (seg == "..") { if (parts.Count > 0) parts.RemoveAt(parts.Count - 1); continue; }
            parts.Add(seg);
        }
        return string.Join('/', parts);
    }

    // ------------------------------------------------------------------ HTML / plain text

    private static readonly HashSet<string> BlockTags = new() { "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "table", "section", "article", "blockquote", "pre", "ul", "ol", "dd", "dt", "hr", "header", "footer", "figcaption" };
    private static readonly HashSet<string> SkipTags = new() { "script", "style", "noscript", "head" };

    /// <summary>Paragraphs of an HTML document: block elements delimit paragraphs; headings and list items keep their role.</summary>
    public static List<ExtractedBlock> HtmlBlocks(byte[] html)
    {
        var text = DecodeBytes(html);
        var blocks = new List<ExtractedBlock>();
        var current = new StringBuilder();
        var kind = BlockKind.Paragraph;
        var skipDepth = 0;
        var rowHasContent = false;

        void Flush()
        {
            var t = Clean(current);
            if (t.Length > 0) blocks.Add(new ExtractedBlock(kind, t));
            current.Clear(); kind = BlockKind.Paragraph;
        }

        var i = 0;
        while (i < text.Length)
        {
            var lt = text.IndexOf('<', i);
            if (lt < 0) { if (skipDepth == 0) current.Append(text[i..]); break; }
            if (lt > i && skipDepth == 0) current.Append(Decode(text[i..lt]));
            if (text.AsSpan(lt).StartsWith("<!--")) { var e = text.IndexOf("-->", lt); i = e < 0 ? text.Length : e + 3; continue; }
            var gt = text.IndexOf(">", lt);
            if (gt < 0) break;
            var tag = text[(lt + 1)..gt].Trim();
            i = gt + 1;
            if (tag.Length == 0) continue;
            var closing = tag[0] == '/';
            var name = new string(tag.TrimStart('/').TakeWhile(c => char.IsLetterOrDigit(c) || c == '-').ToArray()).ToLowerInvariant();
            if (name.Length == 0) continue;
            if (closing)
            {
                if (skipDepth > 0) { if (SkipTags.Contains(name)) skipDepth--; continue; }
                if (name is "td" or "th") { rowHasContent = current.ToString().Trim().Length > 0 || rowHasContent; continue; }
                if (name == "tr") { rowHasContent = false; }
                if (BlockTags.Contains(name)) Flush();
                continue;
            }
            if (SkipTags.Contains(name)) { skipDepth++; Flush(); continue; }
            if (name == "br") { current.Append('\n'); continue; }
            if (name is "td" or "th") { if (rowHasContent) current.Append(" | "); continue; }
            if (BlockTags.Contains(name))
            {
                Flush();
                if (name.Length == 2 && name[0] == 'h' && char.IsDigit(name[1])) kind = BlockKind.Heading;
                else if (name is "li" or "dd" or "dt" or "tr" or "td") kind = BlockKind.ListItem;
            }
        }
        Flush();
        return blocks;
    }

    private static string DecodeBytes(byte[] bytes)
    {
        // UTF-8 first; fall back to the declared Latin-1 when the text is not valid UTF-8.
        try { return new UTF8Encoding(false, true).GetString(bytes); }
        catch (DecoderFallbackException) { return Encoding.Latin1.GetString(bytes); }
    }

    private static string? TitleFromHtml(byte[] html)
    {
        var m = Regex.Match(DecodeBytes(html), "<title[^>]*>(.*?)</title>", RegexOptions.IgnoreCase | RegexOptions.Singleline);
        var t = m.Success ? Clean(new StringBuilder(Decode(m.Groups[1].Value))) : "";
        return t.Length > 0 ? t : null;
    }

    private static ExtractedDocument PlainText(string title, byte[] bytes)
    {
        var text = DecodeBytes(bytes);
        var blocks = text.Split(new[] { "\r\n\r\n", "\n\n", "\r\r" }, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(p => new ExtractedBlock(BlockKind.Paragraph, p.Replace("\r\n", "\n").Replace('\r', '\n')))
            .ToList();
        return new ExtractedDocument(title, Paginate(blocks), blocks.Count == 0 ? new[] { "The file is empty." } : Array.Empty<string>(), "txt");
    }

    private static List<ExtractedPage> Paginate(List<ExtractedBlock> blocks)
    {
        var pages = new List<ExtractedPage>();
        for (var i = 0; i < blocks.Count; i += BlocksPerPage)
            pages.Add(new ExtractedPage($"Page {pages.Count + 1}", blocks.Skip(i).Take(BlocksPerPage).ToList()));
        if (pages.Count == 0) pages.Add(new ExtractedPage("Page 1", Array.Empty<ExtractedBlock>()));
        return pages;
    }

    /// <summary>Collapses spaces; keeps single line breaks inside a paragraph.</summary>
    private static string Clean(StringBuilder sb)
    {
        var s = sb.ToString().Replace('\u00A0', ' ');
        var lines = s.Split('\n').Select(l => string.Join(' ', l.Split(new[] { ' ', '\t' }, StringSplitOptions.RemoveEmptyEntries))).ToArray();
        return string.Join("\n", lines).Trim();
    }

    private static string Decode(string s) => System.Net.WebUtility.HtmlDecode(s);

    private static string Local(string name)
    {
        var idx = name.IndexOf(':');
        return idx >= 0 ? name[(idx + 1)..].ToLowerInvariant() : name.ToLowerInvariant();
    }

    // ------------------------------------------------------------------ minimal XML scanner

    public enum XmlEvent { Start, Attr, Text, End }

    /// <summary>
    /// Yields start tags, their attributes (with the owning element), text nodes and end
    /// tags. Tolerant: no schema, no namespaces, only the predefined and numeric entities.
    /// </summary>
    public static IEnumerable<(XmlEvent Event, string Name, string? Value, string Owner)> XmlScan(string xml)
    {
        var i = 0;
        var n = xml.Length;
        var current = "";
        while (i < n)
        {
            var lt = xml.IndexOf('<', i);
            if (lt < 0) { if (i < n) { var tail = Decode(xml[i..]); if (!string.IsNullOrWhiteSpace(tail)) yield return (XmlEvent.Text, "", tail, current); } yield break; }
            if (lt > i) { var t = Decode(xml[i..lt]); if (!string.IsNullOrWhiteSpace(t)) yield return (XmlEvent.Text, "", t, current); }
            if (xml.AsSpan(lt).StartsWith("<!--")) { var e = xml.IndexOf("-->", lt); i = e < 0 ? n : e + 3; continue; }
            if (xml.AsSpan(lt).StartsWith("<?")) { var e = xml.IndexOf(">", lt); i = e < 0 ? n : e + 1; continue; }
            if (xml.AsSpan(lt).StartsWith("<![CDATA["))
            {
                var e = xml.IndexOf("]]>", lt);
                yield return (XmlEvent.Text, "", xml[(lt + 9)..(e < 0 ? n : e)], current);
                i = e < 0 ? n : e + 3;
                continue;
            }
            if (xml.AsSpan(lt).StartsWith("<!")) { var e = xml.IndexOf(">", lt); i = e < 0 ? n : e + 1; continue; } // DOCTYPE etc.
            var gt = xml.IndexOf(">", lt);
            if (gt < 0) yield break;
            var tag = xml[(lt + 1)..gt];
            i = gt + 1;
            if (tag.StartsWith('/')) { var endName = tag[1..].Trim(); current = ""; yield return (XmlEvent.End, endName, null, ""); continue; }
            var selfClosing = tag.EndsWith('/');
            if (selfClosing) tag = tag[..^1];
            var name = new string(tag.TakeWhile(c => !char.IsWhiteSpace(c)).ToArray());
            current = name;
            yield return (XmlEvent.Start, name, null, name);
            foreach (Match a in Regex.Matches(tag[name.Length..], "([\\w:.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')"))
                yield return (XmlEvent.Attr, a.Groups[1].Value, Decode(a.Groups[2].Success ? a.Groups[2].Value : a.Groups[3].Value), name);
            if (selfClosing) yield return (XmlEvent.End, name, null, "");
        }
    }
}
