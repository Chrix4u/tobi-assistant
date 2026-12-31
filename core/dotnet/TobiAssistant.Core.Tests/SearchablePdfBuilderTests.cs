using System.Text;
using TobiAssistant.Core;
using UglyToad.PdfPig;
using Xunit;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// Regression tests for the TA-001A corrections to searchable-PDF export.
/// Every built PDF is re-opened with PdfPig (the same engine the Windows
/// app uses for import) and assertions run on the EXTRACTED text, so these
/// tests prove the text layer is real, complete and Unicode-correct — not
/// merely that serialization produced bytes.
/// </summary>
public class SearchablePdfBuilderTests : IClassFixture<FontFixture>
{
    private readonly FontFixture _font;
    public SearchablePdfBuilderTests(FontFixture font) => _font = font;

    private static readonly byte[] TinyJpeg = Convert.FromBase64String(
        "/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwcJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPDs0NDT/wAALCAABAAEBAREA/8QAFAABAQAAAAAAAAAAAAAAAAAAAAv/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AJgA/9k=");

    [Fact]
    public void Text_pages_export_and_round_trip()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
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
    public void Empty_page_is_still_emitted_so_numbering_is_preserved()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddTextPage("Page one text.");
        builder.AddTextPage("   \n\n  ");   // nothing recognizable
        builder.AddTextPage("Page three text.");

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        Assert.Equal(3, reopened.NumberOfPages);   // P0-5: never silently skip
        Assert.Contains("Page one", reopened.GetPage(1).Text);
        Assert.Contains("Page three", reopened.GetPage(3).Text);
    }

    [Fact]
    public void Long_text_overflows_into_extra_pages_instead_of_being_lost()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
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

    // P0-2 regression: a word longer than a whole line must hard-break
    // across lines with EVERY character preserved.
    [Fact]
    public void Words_longer_than_a_line_are_hard_broken_without_character_loss()
    {
        var longWord = new string('K', 300); // ~300 chars at 11pt ≫ 495pt line width
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddTextPage("Prefix. " + longWord + " Suffix.");

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        var extracted = string.Join("", reopened.GetPages()
            .SelectMany(p => p.GetWords())
            .Select(w => w.Text));
        // The 300 K characters must all be present after extraction.
        Assert.Equal(300, extracted.Count(c => c == 'K'));
        Assert.Contains("Prefix", string.Join(" ", reopened.GetPages().Select(p => p.Text)));
        Assert.Contains("Suffix", string.Join(" ", reopened.GetPages().Select(p => p.Text)));
    }

    // P0-2 regression: an invisible OCR line wider than the page must be
    // scaled/stacked, never truncated.
    [Fact]
    public void Invisible_ocr_lines_are_never_truncated()
    {
        var longLine = new string('W', 300); // 300 chars cannot fit one A4 width at >= 4pt
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddImagePage(TinyJpeg, 1, 1, new[]
        {
            new OcrLine(longLine, 400f, 10f, 0.50f, 0.05f) // narrow available width too
        });

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        var page = reopened.GetPage(1);
        var wCount = page.GetWords().Sum(w => w.Text.Count(c => c == 'W'));
        Assert.Equal(300, wCount);   // all characters present
    }

    // P0-3 regression: landscape (wide) images must not be cropped.
    [Fact]
    public void Landscape_image_page_keeps_entire_image_and_text_inside_the_page()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddImagePage(TinyJpeg, 2000, 1000, new[]   // landscape scan
        {
            new OcrLine("TOP LEFT CORNER", 10f, 20f, 300f, 40f),
            new OcrLine("BOTTOM RIGHT", 1600f, 900f, 300f, 40f)
        });

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        var page = reopened.GetPage(1);

        // A4 page, portrait, regardless of image orientation.
        Assert.Equal(595, page.Width, 1);
        Assert.Equal(842, page.Height, 1);

        // The image itself is embedded.
        Assert.NotEmpty(page.GetImages());

        // Every piece of invisible text lies INSIDE the media box (nothing
        // clipped off the page edges — the P0-3 defect).
        var text = page.Text;
        Assert.Contains("TOP LEFT CORNER", text);
        Assert.Contains("BOTTOM RIGHT", text);
        foreach (var word in page.GetWords())
        {
            Assert.InRange(word.BoundingBox.Left, -1, page.Width + 1);
            Assert.InRange(word.BoundingBox.Right, -1, page.Width + 1);
            Assert.InRange(word.BoundingBox.Bottom, -1, page.Height + 1);
            Assert.InRange(word.BoundingBox.Top, -1, page.Height + 1);
        }
    }

    // P0-4 regression: Unicode (Ghanaian letters, currency, typography) must
    // survive the export round trip.
    [Theory]
    [InlineData("Kofi Ɛdu Boakye Ɔwusu")]
    [InlineData("ɛyɛ dɛn wɔ Twi")]
    [InlineData("GH¢10,000.00 awarded — “costs follow the event”")]
    [InlineData("N’krumah’s legacy: 50% naïve café")]
    public void Unicode_survives_export_round_trip(string content)
    {
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddTextPage(content);
        builder.AddImagePage(TinyJpeg, 1, 1, new[] { new OcrLine(content, 0.02f, 0.04f, 0.5f, 0.05f) });

        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        var extracted = string.Join(" ", reopened.GetPages().Select(p => p.Text));
        Assert.Contains(content, extracted);
    }

    [Fact]
    public void Characters_without_glyphs_are_counted_not_silent()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddTextPage("Emoji test 🙂 end");
        var pdf = builder.Build();
        Assert.Equal(1, builder.UnrepresentableCharacters);
        using var reopened = PdfDocument.Open(pdf);
        Assert.Contains("Emoji test", reopened.GetPage(1).Text); // rest intact
    }

    [Fact]
    public void WinAnsi_transliteration_is_gone()
    {
        var builder = new SearchablePdfBuilder(_font.Data);
        builder.AddTextPage("ƐƆɛɔ");
        var pdf = builder.Build();
        using var reopened = PdfDocument.Open(pdf);
        Assert.Equal("ƐƆɛɔ", reopened.GetPage(1).Text.Trim());
    }
}

public sealed class FontFixture : IDisposable
{
    public byte[] Data { get; }

    public FontFixture()
    {
        var path = Path.Combine(AppContext.BaseDirectory, "DejaVuSans.ttf");
        if (!File.Exists(path))
            path = Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "..", "core", "fonts", "DejaVuSans.ttf");
        Data = File.ReadAllBytes(path);
    }

    public void Dispose() { }
}

public class TrueTypeFontTests : IClassFixture<FontFixture>
{
    private readonly FontFixture _font;
    public TrueTypeFontTests(FontFixture font) => _font = font;

    [Fact]
    public void Parses_cmap_hmtx_and_head()
    {
        var ttf = new TrueTypeFont(_font.Data);
        Assert.True(ttf.UnitsPerEm is (> 0 and <= 16384));
        Assert.True(ttf.GlyphCount > 100);
        Assert.True(ttf.TryGetGlyph('A', out var gid, out var width));
        Assert.True(gid > 0 && width > 0);
    }

    [Fact]
    public void Ghanaian_letters_have_glyphs()
    {
        var ttf = new TrueTypeFont(_font.Data);
        foreach (var c in "ƐƆɛɔ¢’“—éüß")
            Assert.True(ttf.TryGetGlyph(c, out _, out _), "missing glyph for U+" + ((int)c).ToString("X4"));
    }

    [Fact]
    public void Missing_glyph_is_reported()
    {
        var ttf = new TrueTypeFont(_font.Data);
        Assert.False(ttf.TryGetGlyph(0x1F642, out _, out _)); // 🙂
    }
}
