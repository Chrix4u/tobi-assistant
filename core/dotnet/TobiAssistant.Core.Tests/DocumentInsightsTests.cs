using TobiAssistant.Core;
using Xunit;

public class DocumentInsightsTests
{
    private static TobiDocument Fixture() => new()
    {
        Pages = new TobiPage[] {
            new() { PageIndex = 0, Paragraphs = new[] { "The rent is GH₵ 2000 per month.", "The landlord maintains the roof." } },
            new() { PageIndex = 1, Paragraphs = new[] { "Rent payment is due on 15 January.", "A tenant must send notice." }, LowConfidence = true },
            new() { PageIndex = 2, Paragraphs = Array.Empty<string>() }
        }
    };
    [Fact]
    public void Finds_verbatim_source_with_page_and_confidence_not_invented_answer()
    {
        var doc = Fixture();
        var results = DocumentInsights.Find(doc, TextSegmenter.BuildSentenceIndex(doc), "When is rent payment due?");
        Assert.Equal("Rent payment is due on 15 January.", results.Items[0].Text);
        Assert.Equal(1, results.Items[0].PageIndex);
        Assert.Equal(2, results.Items[0].GlobalIndex);
        Assert.True(results.Items[0].LowConfidence);
        Assert.Equal(1, results.UnreadablePages);
        Assert.Empty(DocumentInsights.Find(doc, TextSegmenter.BuildSentenceIndex(doc), "mortgage").Items);
    }
    [Fact]
    public void Overview_is_bounded_and_labels_missing_pages()
    {
        var doc = Fixture();
        var report = DocumentInsights.Overview(doc, TextSegmenter.BuildSentenceIndex(doc), 2);
        Assert.Equal(new[] {0,1}, report.Items.Select(x => x.PageIndex));
        Assert.Equal(1, report.UnreadablePages);
        Assert.Equal(1, report.LowConfidencePages);
        Assert.Throws<ArgumentException>(() => DocumentInsights.Find(doc, TextSegmenter.BuildSentenceIndex(doc), new string('a',301)));
    }
}
