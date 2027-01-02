using System.Text.RegularExpressions;

namespace TobiAssistant.Core;

/// <summary>An extract from the existing reading index, never generated text.</summary>
public sealed record DocumentExcerpt(int GlobalIndex, int PageIndex, int ParagraphIndex,
    string Text, bool LowConfidence, int MatchedTerms, int QueryTerms);
public sealed record DocumentInsightReport(IReadOnlyList<DocumentExcerpt> Items, int TotalPages,
    int UnreadablePages, int LowConfidencePages);

/// <summary>Offline, deterministic passage discovery. Not a generative answer, legal
/// interpretation, completeness assessment, or verification of the OCR source.</summary>
public static class DocumentInsights
{
    private static readonly Regex TokenPattern = new(@"[\p{L}\p{N}]+", RegexOptions.CultureInvariant);
    private static readonly HashSet<string> StopWords = new(StringComparer.Ordinal)
    {
        "a", "an", "and", "are", "as", "at", "be", "by", "can", "did", "do", "does", "for", "from", "has", "have",
        "how", "i", "in", "is", "it", "me", "of", "on", "or", "please", "show", "that", "the", "this", "to",
        "was", "were", "what", "when", "where", "which", "who", "why", "with", "would", "you"
    };

    public static DocumentInsightReport Find(TobiDocument document, SentenceIndex index, string query, int limit = 10)
    {
        ArgumentNullException.ThrowIfNull(query);
        if (query.Length > 300) throw new ArgumentException("Enter up to 300 characters.");
        var tokens = Tokens(query).Where(t => !StopWords.Contains(t)).Distinct().ToArray();
        if (tokens.Length == 0) return Report(document, index, Array.Empty<DocumentExcerpt>());
        var hits = new List<DocumentExcerpt>();
        foreach (var sentence in index.Sentences)
        {
            var words = Tokens(sentence.Text).ToHashSet(StringComparer.Ordinal);
            var count = tokens.Count(words.Contains);
            if (count > 0) hits.Add(Excerpt(document, sentence, count, tokens.Length));
        }
        return Report(document, index, hits.OrderByDescending(h => h.MatchedTerms)
            .ThenBy(h => h.GlobalIndex).Take(Math.Clamp(limit, 1, 10)).ToList());
    }

    /// <summary>Samples page openings across the readable portion; not a summary of every fact.</summary>
    public static DocumentInsightReport Overview(TobiDocument document, SentenceIndex index, int limit = 6)
    {
        var pageOpenings = index.Sentences.Where(s => !string.IsNullOrWhiteSpace(s.Text))
            .GroupBy(s => s.PageIndex).Select(g => g.First()).ToArray();
        var count = Math.Min(Math.Clamp(limit, 1, 10), pageOpenings.Length);
        var items = new List<DocumentExcerpt>();
        for (var i = 0; i < count; i++)
        {
            var chosen = count == 1 ? 0 : i * (pageOpenings.Length - 1) / (count - 1);
            items.Add(Excerpt(document, pageOpenings[chosen], 0, 0));
        }
        return Report(document, index, items);
    }

    private static IEnumerable<string> Tokens(string value) =>
        TokenPattern.Matches(value).Select(match => match.Value.ToLowerInvariant());

    private static DocumentExcerpt Excerpt(TobiDocument doc, SentenceRef s, int matches, int total) =>
        new(s.GlobalIndex, s.PageIndex, s.ParagraphIndex, s.Text,
            doc.Pages.ElementAtOrDefault(s.PageIndex)?.LowConfidence ?? true, matches, total);

    private static DocumentInsightReport Report(TobiDocument doc, SentenceIndex index, IReadOnlyList<DocumentExcerpt> items) =>
        new(items, doc.PageCount, Math.Max(0, doc.PageCount - index.Sentences.Select(s => s.PageIndex).Distinct().Count()),
            doc.Pages.Count(p => p.LowConfidence));
}
