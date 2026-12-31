using System.Globalization;

namespace TobiAssistant.Core;

/// <summary>
/// Case-insensitive document search across the flattened paragraph list.
/// Mirrors the Kotlin SearchEngine (core/contracts v1).
/// </summary>
public static class SearchEngine
{
    private const int MaxHits = 200;

    public static List<SearchHit> Search(TobiDocument document, SentenceIndex index, string rawQuery)
    {
        var hits = new List<SearchHit>();
        var query = rawQuery?.Trim() ?? string.Empty;
        if (query.Length == 0) return hits;
        var queryLower = query.ToLowerInvariant();
        var textInfo = CultureInfo.InvariantCulture.TextInfo;

        foreach (var paragraph in document.FlatParagraphs)
        {
            var lower = paragraph.Text.ToLowerInvariant();
            var from = 0;
            while (hits.Count < MaxHits)
            {
                var at = lower.IndexOf(queryLower, from, StringComparison.Ordinal);
                if (at < 0) break;
                var paragraphStart = index.IndexOfParagraph(paragraph);
                hits.Add(new SearchHit(
                    paragraph.PageIndex,
                    paragraph.ParagraphIndex,
                    SentenceAt(index, paragraph, at, paragraphStart),
                    paragraphStart < 0 ? 0 : paragraphStart,
                    paragraph.Text,
                    at,
                    at + query.Length));
                from = at + query.Length;
            }
        }
        return hits;
    }

    private static int SentenceAt(SentenceIndex index, FlatParagraph paragraph, int charOffset, int paragraphStart)
    {
        if (paragraphStart < 0) return 0;
        var best = 0;
        var seen = 0;
        for (var i = paragraphStart; i < index.Size; i++)
        {
            var s = index.Sentences[i];
            if (s.PageIndex != paragraph.PageIndex || s.ParagraphIndex != paragraph.ParagraphIndex) break;
            if (charOffset >= seen) best = s.SentenceIndex;
            seen += s.Text.Length + 1;
        }
        return best;
    }
}
