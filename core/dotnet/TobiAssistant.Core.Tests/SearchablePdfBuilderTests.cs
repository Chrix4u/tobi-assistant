using System.Text;
using TobiAssistant.Core;
using UglyToad.PdfPig;
using Xunit;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// Verifies that exported searchable PDFs are valid documents whose text can
/// really be extracted again (QA directive §8: "exported searchable PDFs
/// contain real selectable text"). The built PDF is re-opened with PdfPig,
/// the same engine the Windows app uses for import.
/// </summary>
public class SearchablePdfBuilderTests
{
    [Fact]
    public void Text_pages_export_and_round_trip()
    {
        var builder = new SearchablePdfBuilder();
        builder.AddTextPage("This is the first paragraph.\n\nAnd the second one follows.");
        builder.AddTextPage("Page two content here.");

        var pdf = builder.Build();
        Assert.StartsWith("%PDF", Encoding.ASCII.GetString(pdf, 0, 4));

        using var reopened = PdfDocument.Open(pdf);
        Assert.Equal(2, reopened.NumberOfPages);
        var text = string.Join(" ", reopened.GetPages().Select(p => p.Text));
        Assert.Contains("first paragraph", text);
        Assert.Contains("second one follows", text);
        Assert.Contains("Page two content", text);
    }

    [Fact]
    public void Long_text_overflows_into_extra_pages_instead_of_being_lost()
    {
        var builder = new SearchablePdfBuilder();
        // ~120 wrapped lines: far more than one page can hold (~49 lines).
        var paragraph = string.Join(" ", Enumerable.Repeat(
            "The judgment of the court was delivered in open session before the parties.", 100));
        builder.AddTextPage(paragraph);

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        var text = string.Join(" ", reopened.GetPages().Select(p => p.Text));
        Assert.Contains("open session", text);
        Assert.Contains("parties", text);
        Assert.True(reopened.NumberOfPages >= 2, "overflow must create additional pages, not lose text");
    }

    [Fact]
    public void Image_page_carries_selectable_invisible_text()
    {
        // A real 1x1 white JPEG; OCR line coordinates are given in that same
        // 1x1 pixel space so the geometry math is exercised end to end.
        var jpeg = Convert.FromBase64String(
            "/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwcJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPDs0NDT/wAALCAABAAEBAREA/8QAFAABAQAAAAAAAAAAAAAAAAAAAAv/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AJgA/9k=");

        var builder = new SearchablePdfBuilder();
        builder.AddImagePage(jpeg, 1, 1, new[]
        {
            new OcrLine("TheRepublicofGhana", 0.02f, 0.04f, 0.50f, 0.05f),
            new OcrLine("IN THE HIGH COURT", 0.02f, 0.12f, 0.40f, 0.05f)
        });

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        Assert.Equal(1, reopened.NumberOfPages);
        var pageText = reopened.GetPage(1).Text;
        Assert.Contains("TheRepublicofGhana", pageText);
        Assert.Contains("IN THE HIGH COURT", pageText);

        // The page must also contain the embedded image.
        var images = reopened.GetPage(1).GetImages().ToList();
        Assert.NotEmpty(images);
    }

    [Fact]
    public void WinAnsi_sanitizer_transliterates_ghanaian_letters()
    {
        Assert.Equal("EOBO", PdfText.Sanitize("ƐƆBO"));
        Assert.Equal("N'krumah", PdfText.Sanitize("N’krumah"));
        Assert.DoesNotContain("\u2019", PdfText.Sanitize("it’s"));
    }

    [Fact]
    public void Escaping_handles_parentheses()
    {
        Assert.Equal(@"\(a\)", PdfText.Escape("(a)"));
    }
}

public class PdfPigTextExtractorTests
{
    [Fact]
    public void Extracts_text_from_a_builder_generated_pdf()
    {
        var builder = new SearchablePdfBuilder();
        builder.AddTextPage("Recognized paragraph text.");

        var pdf = builder.Build();
        Assert.Equal(1, PdfPigTextExtractor.GetPageCount(pdf));
        var text = PdfPigTextExtractor.ExtractPageText(pdf, 0);
        Assert.Contains("Recognized paragraph text", text);
    }
}
