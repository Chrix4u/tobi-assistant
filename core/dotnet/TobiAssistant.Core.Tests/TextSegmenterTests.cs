using TobiAssistant.Core;
using Xunit;

namespace TobiAssistant.Core.Tests;

public class TextSegmenterTests
{
    [Fact]
    public void Paragraphs_split_on_blank_lines_and_joins_hard_wraps()
    {
        var raw = "This is the first paragraph\nwrapped over two lines.\n\nSecond paragraph here.";
        var paragraphs = TextSegmenter.SplitParagraphs(raw);
        Assert.Equal(
            new[] { "This is the first paragraph wrapped over two lines.", "Second paragraph here." },
            paragraphs);
    }

    [Fact]
    public void Trailing_hyphens_are_dehyphenated()
    {
        var paragraphs = TextSegmenter.SplitParagraphs("The defen-\ndant appeared in court.");
        Assert.Equal(new[] { "The defendant appeared in court." }, paragraphs);
    }

    [Fact]
    public void Sentences_split_on_terminal_punctuation()
    {
        var sentences = TextSegmenter.SplitSentences("The court dismissed the appeal. Costs follow the event. Thank you.");
        Assert.Equal(3, sentences.Count);
        Assert.Equal("The court dismissed the appeal.", sentences[0]);
    }

    [Fact]
    public void Legal_abbreviations_do_not_split_sentences()
    {
        var text = "In Mensah v. Agyei the court held that s. 5 (1) of the Act applies. Judgment followed.";
        var sentences = TextSegmenter.SplitSentences(text);
        Assert.Equal(2, sentences.Count);
        Assert.Contains("s. 5 (1)", sentences[0]);
        Assert.StartsWith("Judgment", sentences[1]);
    }

    [Fact]
    public void Sentence_index_is_stable_and_ordered()
    {
        var doc = new TobiDocument
        {
            Id = 1, Title = "t",
            Pages = new[]
            {
                new TobiPage { PageIndex = 0, Text = "A one. A two.", Paragraphs = new[] { "A one. A two." } },
                new TobiPage { PageIndex = 1, Text = "B one.", Paragraphs = new[] { "B one." } }
            }
        };
        var index = TextSegmenter.BuildSentenceIndex(doc);
        Assert.Equal(3, index.Size);
        Assert.Equal(0, index.At(0)!.PageIndex);
        Assert.Equal(1, index.At(2)!.PageIndex);
        Assert.Equal(2, index.FirstOfNextParagraph(0)); // next paragraph starts at "B one."
        Assert.Equal(2, index.FirstOfPage(1));
    }
}

public class SearchEngineTests
{
    private static TobiDocument Doc() => new()
    {
        Id = 1, Title = "Judgment",
        Pages = new[]
        {
            new TobiPage
            {
                PageIndex = 0,
                Text = "The plaintiff sued for breach. Defence denied it.",
                Paragraphs = new[] { "The plaintiff sued for breach. Defence denied it." }
            },
            new TobiPage
            {
                PageIndex = 1, Text = "Costs followed the event.",
                Paragraphs = new[] { "Costs followed the event." }
            }
        }
    };

    [Fact]
    public void Search_is_case_insensitive_and_locates_page()
    {
        var doc = Doc();
        var index = TextSegmenter.BuildSentenceIndex(doc);
        var hits = SearchEngine.Search(doc, index, "PLAINTIFF");
        Assert.Single(hits);
        Assert.Equal(0, hits[0].PageIndex);
    }

    [Fact]
    public void Blank_query_returns_nothing()
    {
        var doc = Doc();
        var index = TextSegmenter.BuildSentenceIndex(doc);
        Assert.Empty(SearchEngine.Search(doc, index, "   "));
    }
}
