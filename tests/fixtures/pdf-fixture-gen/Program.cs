using System.Text;
using TobiAssistant.Core;

// Builds synthetic PDF fixtures from the images produced by
// scripts/make_test_images.py. Run from the repository root:
//   dotnet run --project tests/fixtures/pdf-fixture-gen -c Release
// All content is synthetic (no real case data).

var fixturesDir = args.Length > 0
    ? Path.GetFullPath(args[0])
    : Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "tests", "fixtures"));

if (!Directory.Exists(fixturesDir))
{
    Console.Error.WriteLine($"Fixtures directory not found: {fixturesDir}");
    return 1;
}

// Unicode-capable font for the builder (TA-001A P0-4).
var fontPath = Path.Combine(AppContext.BaseDirectory, "DejaVuSans.ttf");
if (!File.Exists(fontPath))
    fontPath = Path.Combine(fixturesDir, "..", "..", "core", "fonts", "DejaVuSans.ttf");
var fontData = File.ReadAllBytes(fontPath);

// ----------------------------------------------------------- native text PDF
var judgment = string.Join("\n",
    "IN THE HIGH COURT OF THE REPUBLIC OF GHANA",
    "SYNTHETIC JUDGMENT FOR ACCESSIBILITY TESTING",
    "",
    "The plaintiff sued for breach of a synthetic contract dated 1 January 2026.",
    "The defendant denied liability and counterclaimed for title to Test Plot 7.",
    "",
    "The burden of proof rests on the party who asserts. The plaintiff proved",
    "the contract, its breach, and the loss suffered. Judgment is entered for",
    "the plaintiff in the sum of GH\u00A210,000.00 with costs of GH\u00A12,000.00.");

{
    var builder = new SearchablePdfBuilder(fontData);
    builder.AddTextPage(judgment);
    builder.AddTextPage("Page two: the court's reasoning continues here. " +
        "The appeal is synthetic, and so is this page. " +
        "It exists so that multipage native-PDF handling can be verified.");
    File.WriteAllBytes(Path.Combine(fixturesDir, "native_text.pdf"), builder.Build());
}

// ----------------------------------------------------------- multipage scanned PDF (image-only)
{
    var builder = new SearchablePdfBuilder(fontData);
    foreach (var page in new[] { "scanned_page_1.jpg", "scanned_page_2.jpg", "scanned_page_3.jpg" })
    {
        var jpeg = File.ReadAllBytes(Path.Combine(fixturesDir, page));
        var (w, h) = SearchablePdfBuilder.JpegSize(jpeg);
        builder.AddImagePage(jpeg, w, h, Array.Empty<OcrLine>()); // image-only: no text layer
    }
    File.WriteAllBytes(Path.Combine(fixturesDir, "multipage_scanned.pdf"), builder.Build());
}

// ----------------------------------------------------------- mixed PDF (text page + image page)
{
    var builder = new SearchablePdfBuilder(fontData);
    builder.AddTextPage(judgment);
    var jpeg = File.ReadAllBytes(Path.Combine(fixturesDir, "scanned_page_1.jpg"));
    var (w, h) = SearchablePdfBuilder.JpegSize(jpeg);
    builder.AddImagePage(jpeg, w, h, Array.Empty<OcrLine>());
    builder.AddTextPage("Final page: mixed-document handling verified.");
    File.WriteAllBytes(Path.Combine(fixturesDir, "mixed.pdf"), builder.Build());
}

// ----------------------------------------------------------- large PDF (100 text pages)
{
    var builder = new SearchablePdfBuilder(fontData);
    var sb = new StringBuilder();
    foreach (var sentence in new[]
    {
        "This is a synthetic large document for performance testing.",
        "Each page repeats this paragraph with a few words of variation.",
        "The quick brown fox jumps over the lazy dog while OCR runs."
    })
    {
        sb.Append(sentence).Append(' ');
    }
    for (var i = 0; i < 100; i++)
    {
        builder.AddTextPage($"PAGE {i + 1} OF 100\n\n{sb}");
    }
    File.WriteAllBytes(Path.Combine(fixturesDir, "large_text.pdf"), builder.Build());
}

// ----------------------------------------------------------- empty & corrupt PDFs
File.WriteAllBytes(Path.Combine(fixturesDir, "empty.pdf"), Array.Empty<byte>());
File.WriteAllBytes(Path.Combine(fixturesDir, "corrupt.pdf"),
    Encoding.ASCII.GetBytes("%PDF-1.4\nthis file is deliberately truncated"));

// ------------------------------------------------- TA-001A §1 layout fixtures
// Multi-column journal page: full-width title, then two text columns.
{
    var builder = new SearchablePdfBuilder(fontData);
    var runs = new List<SearchablePdfBuilder.PositionedRun>();
    runs.Add(new("JOURNAL OF SYNTHETIC ACCESSIBILITY RESEARCH", 60, 60, 16));
    runs.Add(new("Column Reconstruction and Screen Readers", 60, 85, 11));
    var left = new[]
    {
        "This journal page has two text",
        "columns side by side, like a law",
        "report. Reading must finish the",
        "left column completely before",
        "the right column starts, so",
        "sentences never interleave",
        "across the gutter."
    };
    var right = new[]
    {
        "The right column holds different",
        "content. If reconstruction mixed",
        "the columns line by line, the",
        "sentences would be unreadable",
        "and the reading order wrong.",
        "Regression tests assert that",
        "the left column precedes this."
    };
    for (var i = 0; i < left.Length; i++)
        runs.Add(new(left[i], 60, 130 + i * 16, 11));
    for (var i = 0; i < right.Length; i++)
        runs.Add(new(right[i], 320, 130 + i * 16, 11));
    builder.AddPositionedTextPage(runs);
    File.WriteAllBytes(Path.Combine(fixturesDir, "multicolumn.pdf"), builder.Build());
}

// Table page: aligned cells with names, amounts and dates.
{
    var builder = new SearchablePdfBuilder(fontData);
    var runs = new List<SearchablePdfBuilder.PositionedRun>();
    var headerY = 90f;
    runs.Add(new("PAYMENT SCHEDULE (SYNTHETIC)", 60, 60, 14));
    string[][] rows =
    {
        new[] { "Name", "Amount", "Date" },
        new[] { "Kofi Mensah", "GH\u00A21,250.00", "12 March 2024" },
        new[] { "Ama Boakye", "GH\u00A2980.50", "3 April 2024" },
        new[] { "Kwame Owusu", "GH\u00A214,000.00", "27 June 2024" },
        new[] { "Abena Dartey", "GH\u00A2550.25", "15 August 2024" }
    };
    for (var r = 0; r < rows.Length; r++)
    {
        var y = headerY + 20 + r * 18;
        runs.Add(new(rows[r][0], 60, y, 11));
        runs.Add(new(rows[r][1], 250, y, 11));
        runs.Add(new(rows[r][2], 380, y, 11));
    }
    builder.AddPositionedTextPage(runs);
    File.WriteAllBytes(Path.Combine(fixturesDir, "table.pdf"), builder.Build());
}

// Presentation slide: oversized heading, subtitle, bullets, corner note.
{
    var builder = new SearchablePdfBuilder(fontData);
    var runs = new List<SearchablePdfBuilder.PositionedRun>
    {
        new("Reading Technology for Everyone", 60, 70, 32),
        new("Synthetic slide deck \u2014 layout regression", 60, 130, 16),
        new("Large headings must not scramble into body text", 60, 190, 14),
        new("Scattered blocks keep their reading order", 60, 220, 14),
        new("Font sizes drive heading detection, not guesses", 60, 250, 14),
        new("Presenter note: this slide is synthetic.", 350, 480, 10),
        new("42", 280, 800, 9)
    };
    builder.AddPositionedTextPage(runs);
    File.WriteAllBytes(Path.Combine(fixturesDir, "slides.pdf"), builder.Build());
}

// Legal document: numbered clauses, dates, citations, amounts.
{
    var builder = new SearchablePdfBuilder(fontData);
    var runs = new List<SearchablePdfBuilder.PositionedRun>
    {
        new("REPUBLIC OF GHANA", 60, 60, 14),
        new("SYNTHETIC CONTRACTS ACT SCENARIO", 60, 85, 12),
        new("1. This agreement is made on 12 March 2024 between Kofi Mensah", 60, 120, 11),
        new("and Ama Boakye of Accra.", 60, 136, 11),
        new("2. The obligations are set out below.", 60, 160, 11),
        new("2.1 The deposit of GH\u00A22,500.00 is payable within 14 days.", 60, 184, 11),
        new("2.2 Interest accrues at 12.5 per cent per annum.", 60, 200, 11),
        new("(a) each instalment falls due on the 5th of the month;", 60, 224, 11),
        new("(b) late payment attracts a fee of GH\u00A250.00 per day.", 60, 240, 11),
        new("3. Disputes are governed by s. 5 (1) of the Synthetic", 60, 264, 11),
        new("Contracts Act, 2026 (Act 999), and by Mensah v. Boakye", 60, 280, 11),
        new("[2024] GHSC 12, 34 on standard of proof.", 60, 296, 11),
        new("4. Executed at Accra on 3 April 2024.", 60, 320, 11)
    };
    builder.AddPositionedTextPage(runs);
    File.WriteAllBytes(Path.Combine(fixturesDir, "legal.pdf"), builder.Build());
}

// ------------------------------------------------- TA-001B P0-06 court fixture
// Reproduces the structure of the owner's screenshot (Ghanaian writ of
// summons) with fully synthetic parties: centered court headings, BETWEEN +
// party identification rows, numbered clauses with HANGING indents,
// alphabetic and roman sub-clauses and multi-digit clause numbers.
{
    var builder = new SearchablePdfBuilder(fontData);
    var runs = new List<SearchablePdfBuilder.PositionedRun>();
    float CenterX(string text, float size) => (595f - builder.MeasureText(text, size)) / 2f;

    runs.Add(new("IN THE HIGH COURT OF GHANA", CenterX("IN THE HIGH COURT OF GHANA", 14), 60, 14));
    runs.Add(new("HOLDEN AT ACCRA", CenterX("HOLDEN AT ACCRA", 12), 80, 12));
    runs.Add(new("SYNTHETIC WRIT OF SUMMONS SUIT NO. T/1/2027", CenterX("SYNTHETIC WRIT OF SUMMONS SUIT NO. T/1/2027", 11), 100, 11));
    runs.Add(new("BETWEEN", CenterX("BETWEEN", 11), 140, 11));
    runs.Add(new("KOFI MENSAH", 60, 160, 11));
    runs.Add(new("PLAINTIFF", 380, 160, 11));
    runs.Add(new("AND", CenterX("AND", 11), 180, 11));
    runs.Add(new("AMA BOAKYE", 60, 200, 11));
    runs.Add(new("DEFENDANT", 380, 200, 11));

    runs.Add(new("1. The plaintiff claims against the defendant for recovery of the", 60, 230, 11));
    runs.Add(new("sum of GH\u00A212,500.00 being the balance of the purchase price.", 100, 246, 11));
    runs.Add(new("2. The plaintiff relies on the following particulars:", 60, 278, 11));
    runs.Add(new("(a) the purchase price of the property known as Test Plot 7;", 100, 302, 11));
    runs.Add(new("which the defendant has failed to complete;", 135, 318, 11));
    runs.Add(new("(b) general damages for breach of contract;", 100, 342, 11));
    runs.Add(new("(c) interest at 12.5 per cent per annum from 12 March 2024.", 100, 366, 11));
    runs.Add(new("3. Part payments already received were as follows:", 60, 398, 11));
    runs.Add(new("(i) GH\u00A250.00 paid on 3 April 2024;", 100, 422, 11));
    runs.Add(new("(ii) GH\u00A2500.00 paid on 27 June 2024.", 100, 446, 11));
    runs.Add(new("10. The defendant shall file an appearance within 8 days.", 60, 478, 11));
    runs.Add(new("11. The defendant may admit or deny the claim in writing.", 60, 502, 11));
    runs.Add(new("12. DATED this 12th day of January 2027.", 60, 526, 11));

    builder.AddPositionedTextPage(runs);
    File.WriteAllBytes(Path.Combine(fixturesDir, "legal_court.pdf"), builder.Build());
}

// Broken text layer: the ToUnicode map is corrupted to private-use
// codepoints — extraction yields PUA garbage that must be detected and
// re-read with OCR (TA-001A §1 acceptance test 5).
{
    var builder = new SearchablePdfBuilder(fontData);
    var runs = new List<SearchablePdfBuilder.PositionedRun>
    {
        new("This page LOOKS like text but its font map is broken.", 60, 90, 12),
        new("Extraction produces private-use garbage instead of words.", 60, 116, 12),
        new("The importer must detect this and fall back to OCR.", 60, 142, 12)
    };
    builder.AddPositionedTextPage(runs, corruptToUnicode: true);
    File.WriteAllBytes(Path.Combine(fixturesDir, "broken_layer.pdf"), builder.Build());
}

// ----------------------------------------------------------- verify round-trip
foreach (var name in new[] { "native_text.pdf", "multipage_scanned.pdf", "mixed.pdf", "large_text.pdf",
        "multicolumn.pdf", "table.pdf", "slides.pdf", "legal.pdf", "legal_court.pdf", "broken_layer.pdf" })
{
    using var doc = UglyToad.PdfPig.PdfDocument.Open(Path.Combine(fixturesDir, name));
    Console.WriteLine($"{name}: {doc.NumberOfPages} pages, valid PDF");
}

Console.WriteLine("PDF fixtures written to " + fixturesDir);
return 0;
