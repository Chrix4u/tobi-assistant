using System.Text;
using Xunit;
using TobiAssistant.Core.Formats;

namespace TobiAssistant.Core.Tests;

/// <summary>TA-008 Learn formats: DOCX, XLSX, PPTX, HTML, EPUB and plain text over committed fixtures.</summary>
public class RichTextExtractorTests
{
    private static byte[] Fixture(string name)
    {
        var dir = AppContext.BaseDirectory;
        while (dir != null && !Directory.Exists(Path.Combine(dir, ".git"))) dir = Directory.GetParent(dir)?.FullName;
        return File.ReadAllBytes(Path.Combine(dir ?? ".", "tests", "fixtures", "formats", name));
    }

    private static List<string> Texts(ExtractedDocument d) => d.Pages.SelectMany(p => p.Blocks).Select(b => b.Text).ToList();
    private static List<BlockKind> Kinds(ExtractedDocument d) => d.Pages.SelectMany(p => p.Blocks).Select(b => b.Kind).ToList();

    [Fact]
    public void Docx_headings_list_items_and_table_rows_keep_their_roles()
    {
        var d = RichTextExtractor.Extract("sample.docx", Fixture("sample.docx"));
        Assert.Empty(d.Warnings);
        var texts = Texts(d);
        Assert.Equal(new[]
        {
            "Lease Agreement", "1. Parties",
            "This Lease Agreement is made on 12 January 2027 between Kofi Mensah (Landlord) and Ama Boakye (Tenant).",
            "Premises: Plot 7, Ring Road East, Accra", "Term: two years from 1 February 2027", "Monthly rent: GH¢2,000.00",
            "Item | Amount", "Rent | 2,000.00", "After a tab" /* tabs are collapsed to spaces */
        }, texts);
        var kinds = Kinds(d);
        Assert.Equal(BlockKind.Heading, kinds[0]);
        Assert.Equal(BlockKind.Heading, kinds[1]);
        Assert.Equal(BlockKind.Paragraph, kinds[2]);
        Assert.True(kinds[3] == BlockKind.ListItem, string.Join(",", kinds));
        Assert.True(kinds[6] == BlockKind.ListItem, string.Join(",", kinds));   // table row
        Assert.Equal("docx", d.Format);
        Assert.Equal("sample", d.Title);
    }

    [Fact]
    public void Xlsx_reads_shared_strings_numbers_and_inline_strings_per_sheet()
    {
        var d = RichTextExtractor.Extract("sample.xlsx", Fixture("sample.xlsx"));
        Assert.Equal(2, d.Pages.Count);
        Assert.Equal("Rent", d.Pages[0].Title);
        var rent = d.Pages[0].Blocks.Select(b => b.Text).ToList();
        Assert.Equal(new[] { "Sheet: Rent", "Item | Amount | Due", "Rent | 2000 | 2027-02-01", "Utilities | 150.5" }, rent);
        Assert.Equal(BlockKind.Heading, d.Pages[0].Blocks[0].Kind);
        Assert.Equal(BlockKind.ListItem, d.Pages[0].Blocks[1].Kind);
        Assert.Equal(new[] { "Sheet: Notes", "Kept for & signed" }, d.Pages[1].Blocks.Select(b => b.Text).ToList());
    }

    [Fact]
    public void Pptx_one_page_per_slide_with_the_first_text_as_heading()
    {
        var d = RichTextExtractor.Extract("sample.pptx", Fixture("sample.pptx"));
        Assert.Equal(2, d.Pages.Count);
        Assert.Equal("Slide 2", d.Pages[1].Title);
        Assert.Equal(new[] { "Lease Summary", "Prepared for Ama Boakye" }, d.Pages[0].Blocks.Select(b => b.Text).ToList());
        Assert.Equal(BlockKind.Heading, d.Pages[0].Blocks[0].Kind);
        Assert.Equal("GH¢2,000 monthly", d.Pages[1].Blocks[2].Text);
    }

    [Fact]
    public void Html_ignores_scripts_styles_and_keeps_tables()
    {
        var d = RichTextExtractor.Extract("sample.html", Fixture("sample.html"));
        Assert.Equal("Lease notes", d.Title);
        var texts = Texts(d);
        Assert.Equal(new[] { "Parties", "Kofi Mensah & Ama Boakye", "Landlord", "Tenant", "Item | Amount", "Rent | 2000", "After the script" }, texts);
        Assert.DoesNotContain(texts, t => t.Contains("delete everything") || t.Contains("alert"));
        Assert.Equal(BlockKind.Heading, Kinds(d)[0]);
        Assert.Equal(BlockKind.ListItem, Kinds(d)[2]);
    }

    [Fact]
    public void Epub_follows_the_spine_and_reports_missing_chapters()
    {
        var d = RichTextExtractor.Extract("sample.epub", Fixture("sample.epub"));
        Assert.Equal("Tenancy Handbook", d.Title);
        Assert.Equal(2, d.Pages.Count);
        Assert.Equal("Chapter One", d.Pages[0].Title);
        Assert.Equal(new[] { "Chapter One", "Rent is payable on the first day of each month.", "Late payment attracts 12.5 per cent per annum." },
            d.Pages[0].Blocks.Select(b => b.Text).ToList());
        Assert.Equal(new[] { "A chapter listed in the book was not found." }, d.Warnings);
    }

    [Fact]
    public void Plain_text_paragraphs_and_empty_files_are_reported()
    {
        var d = RichTextExtractor.Extract("notes.txt", Fixture("sample.txt"));
        Assert.Equal(new[] { "First paragraph line one\nline two.", "Second paragraph." }, Texts(d));
        var empty = RichTextExtractor.Extract("empty.docx", new byte[] { 1, 2, 3 });
        Assert.Empty(empty.Pages);
        Assert.Single(empty.Warnings);
        Assert.False(RichTextExtractor.IsSupported("photo.png"));
        Assert.True(RichTextExtractor.IsSupported("Brief.DOCX"));
    }

    [Fact]
    public void Long_documents_are_paginated()
    {
        var text = string.Join("\n\n", Enumerable.Range(1, 150).Select(i => $"Paragraph {i}."));
        var d = RichTextExtractor.Extract("long.txt", Encoding.UTF8.GetBytes(text));
        Assert.Equal(3, d.Pages.Count);                       // 60 + 60 + 30
        Assert.Equal(60, d.Pages[0].Blocks.Count);
        Assert.Equal("Page 3", d.Pages[2].Title);
    }
}
