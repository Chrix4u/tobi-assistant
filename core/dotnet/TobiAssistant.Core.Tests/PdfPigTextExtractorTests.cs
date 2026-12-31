using TobiAssistant.Core;
using UglyToad.PdfPig;
using Xunit;

namespace TobiAssistant.Core.Tests;

public class PdfPigTextExtractorTests : IClassFixture<FontFixture>
{
    private readonly FontFixture _font;
    public PdfPigTextExtractorTests(FontFixture font) => _font = font;

    [Fact]
    public void Extracts_text_from_a_builder_generated_pdf()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddTextPage("Recognized paragraph text.");

        var pdf = builder.Build();
        Assert.Equal(1, PdfPigTextExtractor.GetPageCount(pdf));
        var text = PdfPigTextExtractor.ExtractPageText(pdf, 0);
        Assert.Contains("Recognized paragraph text", text);
    }
}
