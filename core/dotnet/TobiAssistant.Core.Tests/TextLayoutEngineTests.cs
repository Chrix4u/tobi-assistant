using System.Text;
using TobiAssistant.Core;
using Xunit;
using UglyToad.PdfPig;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// TA-001A §1 regression tests: layout-aware extraction on the generated
/// fixtures — multi-column reading order, table rows, slides, legal text,
/// broken text layers and the adaptive word-gap engine.
/// </summary>
public class TextLayoutEngineTests : IClassFixture<FontFixture>
{
    private readonly FontFixture _font;
    public TextLayoutEngineTests(FontFixture font) => _font = font;

    private string FixturePath(string name) =>
        Path.Combine(FindRepoRoot(), "tests", "fixtures", name);

    private static string FindRepoRoot()
    {
        var dir = AppContext.BaseDirectory;
        while (dir != null && !Directory.Exists(Path.Combine(dir, ".git")))
            dir = Directory.GetParent(dir)?.FullName;
        return dir ?? AppContext.BaseDirectory;
    }

    private PageLayout ExtractFixture(string name, int page = 0) =>
        PdfPigTextExtractor.ExtractPageLayout(FixturePath(name), page);

    // ------------------------------------------------------------ pure engine

    [Fact]
    public void Word_gaps_split_words_only_at_real_spaces()
    {
        // Intra-word gaps are tight; the inter-word gap is wide.
        var atoms = Word("Kofi", 60).Concat(Word("Mensah", 60 + 4 * 7 + 6)).ToList();
        var text = TextLayoutEngine.BuildLineText(atoms);
        Assert.Equal("Kofi Mensah", text);
    }

    [Fact]
    public void Justified_tight_text_is_not_split_into_letters()
    {
        // All gaps are tiny (kerning): no spaces may be invented.
        var atoms = new List<TextAtom>();
        var x = 60.0;
        foreach (var glyph in "court")
        {
            atoms.Add(new TextAtom(glyph.ToString(), x, x + 6, 700, 11, "F"));
            x += 6.2; // 0.2pt advance beyond the glyph box
        }
        Assert.Equal("court", TextLayoutEngine.BuildLineText(atoms));
    }

    [Fact]
    public void Explicit_space_atoms_are_preserved()
    {
        var atoms = new List<TextAtom>
        {
            new("Kofi", 60, 84, 700, 11, "F"),
            new(" ", 84, 90, 700, 11, "F"),
            new("Ama", 90, 108, 700, 11, "F")
        };
        Assert.Equal("Kofi Ama", TextLayoutEngine.BuildLineText(atoms));
    }

    [Fact]
    public void Adaptive_ratio_keeps_bimodal_lines_intact()
    {
        // A line mixing wide word gaps with tight kerning: the adaptive
        // threshold sits BETWEEN the two clusters.
        var ratios = new List<double> { 0.5, 0.6, 0.55, 1.8, 1.9, 2.0 };
        var ratio = TextLayoutEngine.AdaptiveSpaceRatio(ratios);
        Assert.InRange(ratio, 0.8, 1.6);
        Assert.Equal(1.0, TextLayoutEngine.AdaptiveSpaceRatio(new List<double> { 0.5, 0.6, 0.55, 0.62 }));
    }

    [Fact]
    public void Hyphenated_line_breaks_rejoin_in_reading_text()
    {
        var lines = new List<LayoutLine>
        {
            new("the court inter-", 60, 700, 100, 13, 11, LineKind.Body),
            new("pretation is clear", 60, 686, 100, 13, 11, LineKind.Body)
        };
        Assert.Equal("the court interpretation is clear", TextLayoutEngine.JoinParagraphLines(lines));
    }

    [Fact]
    public void Hyphen_before_uppercase_is_kept()
    {
        var lines = new List<LayoutLine>
        {
            new("GH-", 60, 700, 40, 13, 11, LineKind.Body),
            new("SC citation", 60, 686, 80, 13, 11, LineKind.Body)
        };
        Assert.Equal("GH- SC citation", TextLayoutEngine.JoinParagraphLines(lines));
    }

    [Fact]
    public void Adjacent_baselines_are_one_line_when_close()
    {
        var atoms = new List<TextAtom>();
        for (var i = 0; i < 4; i++)
            atoms.Add(new TextAtom("a", 60 + i * 6, 66 + i * 6, 700, 11, "F"));
        var rows = TextLayoutEngine.BuildRows(atoms, 11);
        Assert.Single(rows);
    }

    // ------------------------------------------------------------ fixtures

    [Fact]
    public void Multicolumn_page_reads_left_column_completely_first()
    {
        var layout = ExtractFixture("multicolumn.pdf");
        var text = layout.ReadingText;
        var leftTail = text.IndexOf("across the gutter.", StringComparison.Ordinal);
        var rightHead = text.IndexOf("The right column holds different", StringComparison.Ordinal);
        Assert.True(leftTail >= 0, "left column content missing: " + text);
        Assert.True(rightHead >= 0, "right column content missing");
        Assert.True(leftTail < rightHead, "columns interleaved: " + text);
    }

    [Fact]
    public void Table_rows_keep_names_figures_and_dates_together()
    {
        var layout = ExtractFixture("table.pdf");
        var text = layout.ReadingText;
        Assert.Contains("Kofi Mensah", text);          // name NOT joined
        Assert.DoesNotContain("KofiMensah", text);
        Assert.Contains("GH\u00A21,250.00", text);     // amount intact
        Assert.Contains("12 March 2024", text);        // date intact
        // row-major order: name before its amount before its date
        var row = text.IndexOf("Kofi Mensah", StringComparison.Ordinal);
        Assert.True(row >= 0);
        var amount = text.IndexOf("GH\u00A21,250.00", StringComparison.Ordinal);
        Assert.True(amount > row, "amount must follow the name in the same row");
        Assert.True(text.IndexOf("12 March 2024", StringComparison.Ordinal) > amount);
    }

    [Fact]
    public void Slide_headings_are_detected_and_ordered()
    {
        var layout = ExtractFixture("slides.pdf");
        var heading = layout.Blocks.FirstOrDefault(b => b.Kind == BlockKind.Heading);
        Assert.NotNull(heading);
        Assert.Contains("Reading Technology for Everyone", heading!.Text);
        // Reading order: title before subtitle before bullets
        var text = layout.ReadingText;
        Assert.True(text.IndexOf("Reading Technology", StringComparison.Ordinal)
                    < text.IndexOf("Synthetic slide deck", StringComparison.Ordinal));
        Assert.True(text.IndexOf("Scattered blocks", StringComparison.Ordinal)
                    < text.IndexOf("Presenter note", StringComparison.Ordinal));
        // The page number is excluded from the reconstructed text
        var rawLines = string.Join("\n", layout.Lines.Select(l => l.Text));
        Assert.DoesNotContain("42", layout.ReadingText);
    }

    [Fact]
    public void Legal_references_dates_and_amounts_survive_exactly()
    {
        var layout = ExtractFixture("legal.pdf");
        var text = layout.ReadingText;
        Assert.Contains("12 March 2024", text);
        Assert.Contains("s. 5 (1)", text);
        Assert.Contains("Mensah v. Boakye", text);
        Assert.Contains("[2024] GHSC 12, 34", text);
        Assert.Contains("GH\u00A22,500.00", text);
        Assert.Contains("GH\u00A250.00", text);
        Assert.Contains("12.5 per cent", text);
        // numbered clauses keep their numbers; list items are structured
        Assert.Contains("1. This agreement is made", text);
        Assert.Contains("(a) each instalment", text);
        Assert.Contains(BlockKind.ListItem, layout.Blocks.Select(b => b.Kind));
        // the parenthesized legal form "(a) …" is classified as a list item
        Assert.Contains(layout.Blocks, b => b.Kind == BlockKind.ListItem && b.Text.StartsWith("(a)"));
        Assert.Contains(layout.Blocks, b => b.Kind == BlockKind.ListItem && b.Text.StartsWith("2. The obligations"));
    }

    [Fact]
    public void Broken_text_layer_is_flagged_and_routed_to_ocr()
    {
        var layout = ExtractFixture("broken_layer.pdf");
        Assert.False(string.IsNullOrEmpty(layout.RawText), "corrupt layer should still extract raw bytes");
        var report = TextLayerReliability.Evaluate(layout.RawText);
        Assert.False(report.Reliable, "PUA soup must be unreliable: " + TextLayerReliability.Describe(report));
        var kind = ImportPolicy.Classify(layout.RawText.Length, hasContentImage: false, nativeReliable: report.Reliable);
        Assert.Equal(PageKind.UnreliableText, kind);
    }

    [Fact]
    public void RawText_is_line_faithful_reading_text_is_paragraph_joined()
    {
        var layout = ExtractFixture("legal.pdf");
        // Raw keeps the hard line breaks of the layer...
        Assert.Contains("between Kofi Mensah\n", layout.RawText);
        // ...while reading text joins them into flowing paragraphs.
        Assert.Contains("between Kofi Mensah and Ama Boakye of Accra.", layout.ReadingText);
    }

    [Fact]
    public void Native_text_fixture_still_round_trips_through_the_engine()
    {
        var layout = ExtractFixture("native_text.pdf", 0);
        Assert.Contains("IN THE HIGH COURT", layout.ReadingText);
        Assert.Contains("GH\u00A210,000.00", layout.ReadingText);
        Assert.Contains("the plaintiff", layout.ReadingText);
    }

    // ------------------------------------------------------------ helpers

    private static IEnumerable<TextAtom> Word(string word, double x)
    {
        var cursor = x;
        foreach (var c in word)
        {
            yield return new TextAtom(c.ToString(), cursor, cursor + 7, 700, 11, "F");
            cursor += 7;
        }
    }
}

/// <summary>Reliability detector unit tests (TA-001A §1).</summary>
public class TextLayerReliabilityTests
{
    [Theory]
    [InlineData("", true)]          // empty is fine (handled as blank page)
    [InlineData("Normal text with words.", true)]
    [InlineData("Bad \uFFFD layer", false)]
    [InlineData("\uE001\uE002\uE003\uE004\uE005\uE006 text", false)]
    [InlineData("cid:1 cid:2 cid:3 markers", false)]
    [InlineData("\u0001\u0002\u0003\u0004\u0005 junk", false)]
    [InlineData("abcdefghij", true)] // short, no verdict on spacing
    [InlineData("word", true)]
    public void Detects_broken_layers(string text, bool expectedReliable)
    {
        if (text.Length >= 200 && expectedReliable)
        {
            // long no-space strings are only judged when space-starved
        }
        Assert.Equal(expectedReliable, TextLayerReliability.Evaluate(text).Reliable);
    }

    [Fact]
    public void Space_starved_long_text_is_unreliable()
    {
        var sb = new StringBuilder();
        for (var i = 0; i < 50; i++) sb.Append("wordjoined");
        Assert.False(TextLayerReliability.Evaluate(sb.ToString()).Reliable);
    }

    [Fact]
    public void Garbled_symbol_soup_is_unreliable()
    {
        var soup = new string('\u2666', 60);
        Assert.False(TextLayerReliability.Evaluate(soup).Reliable);
    }
}
