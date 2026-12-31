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

// ----------------------------------------------------------- verify round-trip
foreach (var name in new[] { "native_text.pdf", "multipage_scanned.pdf", "mixed.pdf", "large_text.pdf" })
{
    using var doc = UglyToad.PdfPig.PdfDocument.Open(Path.Combine(fixturesDir, name));
    Console.WriteLine($"{name}: {doc.NumberOfPages} pages, valid PDF");
}

Console.WriteLine("PDF fixtures written to " + fixturesDir);
return 0;
