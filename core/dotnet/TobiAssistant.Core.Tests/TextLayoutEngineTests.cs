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
    public void Hyphenated_breaks_join_without_space_and_never_rewrite()
    {
        // P0-01 conservative hyphenation: the hyphen is preserved exactly —
        // the engine never decides whether "inter-pretation" was a typeset
        // word break or a genuine compound. No character is added or removed.
        var lines = new List<LayoutLine>
        {
            new("the court inter-", 60, 700, 100, 13, 11, LineKind.Body),
            new("pretation is clear", 60, 686, 100, 13, 11, LineKind.Body)
        };
        Assert.Equal("the court inter-pretation is clear", TextLayoutEngine.JoinParagraphLines(lines));
    }

    [Fact]
    public void Hyphenated_identifier_rejoins_with_no_injected_space()
    {
        var lines = new List<LayoutLine>
        {
            new("GH-", 60, 700, 40, 13, 11, LineKind.Body),
            new("SC citation", 60, 686, 80, 13, 11, LineKind.Body)
        };
        // 0.1.2 inserted a space ("GH- SC") — an alteration of an identifier.
        Assert.Equal("GH-SC citation", TextLayoutEngine.JoinParagraphLines(lines));
    }

    [Fact]
    public void Hyphen_after_space_is_a_dash_and_joins_with_space()
    {
        var lines = new List<LayoutLine>
        {
            new("the plaintiff claims -", 60, 700, 140, 13, 11, LineKind.Body),
            new("and the court agrees", 60, 686, 120, 13, 11, LineKind.Body)
        };
        Assert.Equal("the plaintiff claims - and the court agrees", TextLayoutEngine.JoinParagraphLines(lines));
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

    // ------------------------------------------------------------ markers (P0-01)

    [Theory]
    [InlineData("1. This agreement", true)]
    [InlineData("12. Multi-digit clauses", true)]
    [InlineData("9999. Upper limit", true)]
    [InlineData("1) Bracketed numbering", true)]
    [InlineData("2.1 Multi-level clause", true)]
    [InlineData("1.2.3 Three levels", true)]
    [InlineData("10(a) Nested legal numbering", true)]
    [InlineData("5(1)(ii) Multiple groups", true)]
    [InlineData("a. Alphabetic clause", true)]
    [InlineData("bb. Double letter", true)]
    [InlineData("i. Roman item", true)]
    [InlineData("iv. Roman four", true)]
    [InlineData("iii. Roman three", true)]
    [InlineData("xiv. Subtractive roman", true)]
    [InlineData("(a) parenthesized", true)]
    [InlineData("(12) parenthesized digits", true)]
    [InlineData("(iii) parenthesized roman", true)]
    [InlineData("- dash bullet", true)]
    [InlineData("\u2022 glyph bullet", true)]
    [InlineData("s. 5 (1) citation abbreviation", false)]   // excluded initial
    [InlineData("no. 4 citation", false)]
    [InlineData("12.5 per cent starts lowercase", false)]  // wrapped decimal
    [InlineData("5(1) of the Act starts lowercase", false)]
    [InlineData("mix. not a roman numeral", false)]
    [InlineData("ivx. invalid roman sequence", false)]
    [InlineData("2024 was the year", false)]
    [InlineData("The 1. clause mid-sentence", false)]
    [InlineData("inter-", false)]
    public void Marker_grammar_recognizes_legal_numbering(string line, bool expected)
    {
        var marker = TextLayoutEngine.ParseMarker(line);
        Assert.Equal(expected, marker != null);
    }

    [Fact]
    public void Numbered_clauses_split_before_paragraph_grouping()
    {
        // Uniform spacing, no indents: 0.1.2 merged clause 2 into clause 1's
        // paragraph. P0-01 recognizes the marker BEFORE grouping.
        var lines = new List<LayoutLine>
        {
            new("1. This agreement is made on 12 March 2024.", 60, 100, 240, 13, 11, LineKind.Body),
            new("2. The obligations are set out below.", 60, 113, 220, 13, 11, LineKind.Body),
            new("3. Executed at Accra on 3 April 2024.", 60, 126, 200, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 13, 595, 842);
        Assert.Equal(3, blocks.Count);
        Assert.All(blocks, b => Assert.Equal(BlockKind.ListItem, b.Kind));
        Assert.Equal("1. This agreement is made on 12 March 2024.", blocks[0].Text);
        Assert.Equal("2. The obligations are set out below.", blocks[1].Text);
    }

    [Fact]
    public void Hanging_indent_continuations_stay_inside_their_clause()
    {
        // Legal clause with hanging indent: marker column 60, content 95.
        // 0.1.2's indent rule split every continuation into a new paragraph.
        var lines = new List<LayoutLine>
        {
            new("5. The plaintiff shall within 14 days deliver to the", 60, 100, 260, 13, 11, LineKind.Body),
            new("defendant a copy of every pleading filed in this", 95, 113, 250, 13, 11, LineKind.Body),
            new("suit, namely the writ and the statement of claim.", 95, 126, 250, 13, 11, LineKind.Body),
            new("6. The defendant may apply for directions.", 60, 139, 230, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 13, 595, 842);
        Assert.Equal(2, blocks.Count);
        Assert.Contains("suit, namely the writ", blocks[0].Text); // continuation kept
        Assert.StartsWith("6. The defendant", blocks[1].Text);
    }

    [Fact]
    public void Wide_hanging_continuation_is_not_mistaken_for_centered()
    {
        // Regression (Kotlin twin caught it): a full-measure continuation at
        // the hanging position has near-equal margins (100 vs 86 here) and
        // satisfies the centering test — but a line at the clause's content
        // column is a CONTINUATION by definition and must never split off.
        var lines = new List<LayoutLine>
        {
            new("5. The plaintiff shall within 14 days deliver to the", 60, 100, 260, 13, 11, LineKind.Body),
            new("defendant a copy of every pleading together with all witness statements filed.", 100, 113, 409, 13, 11, LineKind.Body),
            new("6. The defendant may apply for directions.", 60, 139, 230, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 13, 595, 842);
        Assert.Equal(2, blocks.Count);
        Assert.Equal(BlockKind.ListItem, blocks[0].Kind);
        Assert.Contains("witness statements", blocks[0].Text); // continuation kept inside clause 5
        Assert.StartsWith("6. The defendant", blocks[1].Text);
    }

    [Fact]
    public void Next_clause_splits_even_when_previous_clause_wrapped()
    {
        // Real legal documents: clause 1 wraps mid-sentence (no trailing
        // punctuation), clause 2 still starts its own clause.
        var lines = new List<LayoutLine>
        {
            new("1. First numbered clause of the document", 60, 120, 240, 13, 11, LineKind.Body),
            new("with its wrapped second line", 60, 133, 170, 13, 11, LineKind.Body),
            new("2. Second numbered clause follows here", 60, 146, 230, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 13, 595, 842);
        Assert.Equal(2, blocks.Count);
        Assert.StartsWith("2. Second", blocks[1].Text);
        Assert.StartsWith("1. First", blocks[0].Text);
        Assert.Contains("wrapped second line", blocks[0].Text);
    }

    [Fact]
    public void Wrapped_citation_is_not_a_new_clause()
    {
        // "…under section\n5(1) of the Act…" — continuation lines starting
        // with numbers must not break the paragraph (P0-01 guard).
        var lines = new List<LayoutLine>
        {
            new("Disputes are governed by section", 60, 100, 180, 13, 11, LineKind.Body),
            new("5(1) of the Act, which provides a right of reply.", 60, 113, 260, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 13, 595, 842);
        Assert.Single(blocks);
        Assert.Equal(BlockKind.Paragraph, blocks[0].Kind);
        Assert.Contains("5(1) of the Act", blocks[0].Text);
    }

    [Fact]
    public void Centered_headings_form_their_own_blocks()
    {
        var lines = new List<LayoutLine>
        {
            new("IN THE HIGH COURT OF GHANA", 190, 100, 215, 16, 14, LineKind.Body),
            new("HOLDEN AT ACCRA", 230, 120, 135, 15, 14, LineKind.Body),
            new("The body of the writ follows the court heading and", 60, 160, 280, 13, 11, LineKind.Body),
            new("continues on the next line.", 60, 173, 150, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 14, 595, 842);
        Assert.Equal(2, blocks.Count); // merged centered title + one body paragraph
        Assert.Equal(BlockKind.Heading, blocks[0].Kind);
        Assert.Contains("IN THE HIGH COURT", blocks[0].Text);
        Assert.Contains("HOLDEN AT ACCRA", blocks[0].Text); // consecutive centered merge
        Assert.Equal(BlockKind.Paragraph, blocks[1].Kind);
        Assert.Contains("continues on the next line", blocks[1].Text);
    }

    [Fact]
    public void Party_identification_rows_are_separate_blocks()
    {
        var lines = new List<LayoutLine>
        {
            new("BETWEEN", 270, 100, 55, 13, 11, LineKind.Body),
            new("KOFI MENSAH                    PLAINTIFF", 60, 120, 330, 13, 11, LineKind.Body),
            new("AND", 280, 135, 35, 13, 11, LineKind.Body),
            new("AMA BOAKYE                     DEFENDANT", 60, 150, 320, 13, 11, LineKind.Body)
        };
        var blocks = TextLayoutEngine.BuildBlocks(lines, 11, 13, 595, 842);
        Assert.Equal(4, blocks.Count); // every row its own block — never merged
        Assert.Contains("PLAINTIFF", blocks[1].Text);
        Assert.Contains("DEFENDANT", blocks[3].Text);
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

    // ---------------------------------------------------- P0-06 court fixture

    [Fact]
    public void Court_fixture_headings_parties_and_clauses_reconstruct_exactly()
    {
        // Reproduces the structure of the owner's screenshot (synthetic
        // parties): centered court headings, party identification rows,
        // numbered clauses with hanging indents, (a)/(i) sub-clauses and
        // multi-digit clause numbers (P0-01 + P0-06).
        var layout = ExtractFixture("legal_court.pdf");
        var text = layout.ReadingText;
        var blocks = layout.Blocks;

        // Centered court heading is its own (first) heading block.
        Assert.Equal(BlockKind.Heading, blocks[0].Kind);
        Assert.Contains("IN THE HIGH COURT OF GHANA", blocks[0].Text);
        Assert.Contains("HOLDEN AT ACCRA", blocks[0].Text);
        Assert.Contains("SYNTHETIC WRIT OF SUMMONS", blocks[0].Text);

        // Party identification rows: separate blocks, labels intact.
        var partyRows = blocks.Where(b => b.Text.Contains("PLAINTIFF") || b.Text.Contains("DEFENDANT")).ToList();
        Assert.Equal(2, partyRows.Count);
        Assert.Contains("KOFI MENSAH", partyRows[0].Text);
        Assert.Contains("AMA BOAKYE", partyRows[1].Text);

        // Names, dates and figures survive EXACTLY (valid embedded text).
        Assert.Contains("GH\u00A212,500.00", text);
        Assert.Contains("12 March 2024", text);
        Assert.Contains("GH\u00A250.00 paid on 3 April 2024", text);
        Assert.Contains("12.5 per cent per annum", text);
        Assert.Contains("Test Plot 7", text);
        Assert.Contains("12th day of January 2027", text);

        // Every numbered clause is a separate list item — none merged,
        // none missing, continuation lines INSIDE their clause.
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("1. The plaintiff claims") && b.Text.EndsWith("purchase price."));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("2. The plaintiff relies"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("(a) the purchase price") && b.Text.EndsWith("failed to complete;"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("(b) general damages"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("(c) interest at 12.5"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("3. Part payments"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("(i) GH\u00A250.00"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("(ii) GH\u00A2500.00"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("10. The defendant shall file"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("11. The defendant may admit"));
        Assert.Contains(blocks, b => b.Kind == BlockKind.ListItem &&
            b.Text.StartsWith("12. DATED this 12th day"));

        // Reading order: heading -> parties -> clauses in numbered order.
        Assert.True(text.IndexOf("PLAINTIFF", StringComparison.Ordinal) <
                    text.IndexOf("1. The plaintiff claims", StringComparison.Ordinal));
        Assert.True(text.IndexOf("(c) interest", StringComparison.Ordinal) <
                    text.IndexOf("3. Part payments", StringComparison.Ordinal));
        Assert.True(text.IndexOf("(ii) GH\u00A2500.00", StringComparison.Ordinal) <
                    text.IndexOf("10. The defendant", StringComparison.Ordinal));
    }

    // ------------------------------------------------------------ hybrid (P0-03)

    [Fact]
    public void Hybrid_blocks_include_image_only_ocr_content()
    {
        // The P0-03 defect: merged native+OCR text was stored, but the layout
        // blocks carried native-only content, and the reader preferred the
        // blocks — image text was INVISIBLE. EncodeHybrid fixes the blocks.
        var nativeLayout = new PageLayout(
            "Native paragraph one.\nNative paragraph two.",
            new List<LayoutLine>
            {
                new("Native paragraph one.", 60, 100, 200, 13, 11, LineKind.Body),
                new("Native paragraph two.", 60, 116, 200, 13, 11, LineKind.Body)
            },
            new List<LayoutBlock> { new(BlockKind.Paragraph, "Native paragraph one.", 0) });
        var ocrLines = new List<OcrLine>
        {
            new("Native paragraph one.", 10, 10, 200, 14),                 // duplicate — dropped
            new("STAMPED NOTE FROM AN EMBEDDED IMAGE", 10, 300, 260, 14),  // image-only
            new("with a second stamped line", 10, 310, 200, 14)            // image-only
        };

        var imageLines = NativeOcrMerger.ExtractImageLines(nativeLayout.ReadingText, ocrLines);
        Assert.Equal(2, imageLines.Count); // the duplicate was dropped, image lines kept

        var json = PageLayoutJson.EncodeHybrid(nativeLayout, imageLines, 1240, 1754, 595, 842);
        var parsed = PageLayoutJson.Parse(json)!;

        // blocks = 1 native + 1 grouped image block — ALL recognized content
        Assert.Equal(2, parsed.Blocks.Count);
        Assert.Contains("STAMPED NOTE FROM AN EMBEDDED IMAGE", parsed.Blocks[1].Text);
        Assert.Contains("with a second stamped line", parsed.Blocks[1].Text);

        var reading = string.Join("\n\n", parsed.Blocks.Select(b => b.Text));
        Assert.Contains("Native paragraph one.", reading);
        Assert.Contains("STAMPED NOTE", reading);
        Assert.DoesNotContain("one. Native paragraph one.", reading);     // no duplication

        // native lines + image lines are both present for original-view highlight
        Assert.Equal(4, parsed.Lines.Count);
        Assert.Contains(parsed.Lines, l => l.Text.Contains("STAMPED NOTE"));
    }

    [Fact]
    public void Distant_image_only_lines_form_separate_blocks()
    {
        var nativeLayout = new PageLayout(
            "Body text.", new List<LayoutLine> { new("Body text.", 60, 100, 80, 13, 11, LineKind.Body) },
            new List<LayoutBlock> { new(BlockKind.Paragraph, "Body text.", 0) });
        var imageLines = NativeOcrMerger.ExtractImageLines("Body text.", new List<OcrLine>
        {
            new("Top image caption", 10, 100, 150, 14),
            new("Bottom image caption far away", 10, 900, 200, 14)
        });
        var parsed = PageLayoutJson.Parse(PageLayoutJson.EncodeHybrid(
            nativeLayout, imageLines, 1240, 1754, 595, 842))!;
        // two distant image regions -> two separate paragraph blocks
        Assert.Equal(3, parsed.Blocks.Count);
        Assert.Contains(parsed.Blocks, b => b.Text.Contains("Top image caption"));
        Assert.Contains(parsed.Blocks, b => b.Text.Contains("Bottom image caption"));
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
