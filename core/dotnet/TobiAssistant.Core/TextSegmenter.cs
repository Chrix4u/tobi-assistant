namespace TobiAssistant.Core;

/// <summary>
/// Splits raw page text into paragraphs and paragraphs into sentences.
/// Same rules as the Kotlin implementation, tuned for legal and academic
/// English documents (e.g. "s. 5 (1)", "v." must not split sentences).
/// </summary>
public static class TextSegmenter
{
    private static readonly HashSet<string> Abbreviations = new(StringComparer.OrdinalIgnoreCase)
    {
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "v", "no", "s", "reg",
        "art", "sec", "ed", "eds", "vol", "chap", "fig", "e.g", "i.e", "etc",
        "al", "ca", "cf", "ibid", "rd", "hon", "rev", "capt", "sgt", "esq"
    };

    /// <summary>Normalizes text: strips CR, trims lines, collapses blank runs.</summary>
    public static string Normalize(string raw)
    {
        if (string.IsNullOrEmpty(raw)) return string.Empty;
        var cleaned = raw.Replace("\r\n", "\n").Replace('\r', '\n');
        var sb = new System.Text.StringBuilder(cleaned.Length);
        var inBlank = false;
        foreach (var line in cleaned.Split('\n'))
        {
            var trimmed = line.Trim();
            if (trimmed.Length == 0)
            {
                // Upgrade the previous line break into a paragraph break
                // (blank lines must survive normalization).
                if (sb.Length > 0 && !sb.ToString().EndsWith("\n\n")) sb.Append('\n');
                inBlank = true;
            }
            else
            {
                sb.Append(trimmed).Append('\n');
                inBlank = false;
            }
        }
        return sb.ToString().Trim('\n');
    }

    /// <summary>
    /// Splits page text into paragraphs: blocks of consecutive non-empty lines,
    /// hard-wrapped lines joined with a space, trailing hyphens removed.
    /// </summary>
    public static List<string> SplitParagraphs(string pageText)
    {
        var normalized = Normalize(pageText);
        if (normalized.Length == 0) return new List<string>();

        var paragraphs = new List<string>();
        var current = new System.Text.StringBuilder();
        foreach (var line in normalized.Split('\n'))
        {
            var trimmed = line.Trim();
            if (trimmed.Length == 0)
            {
                if (current.Length > 0) { paragraphs.Add(current.ToString()); current.Clear(); }
                continue;
            }
            if (current.Length == 0)
            {
                current.Append(trimmed);
            }
            else if (current[current.Length - 1] == '-')
            {
                current.Length -= 1;
                current.Append(trimmed);
            }
            else
            {
                current.Append(' ').Append(trimmed);
            }
        }
        if (current.Length > 0) paragraphs.Add(current.ToString());
        return paragraphs;
    }

    /// <summary>Splits one paragraph into sentences.</summary>
    public static List<string> SplitSentences(string paragraph)
    {
        var text = paragraph.Trim();
        var result = new List<string>();
        if (text.Length == 0) return result;

        var current = new System.Text.StringBuilder();
        for (var i = 0; i < text.Length; i++)
        {
            var c = text[i];
            current.Append(c);
            if (c is '.' or '!' or '?')
            {
                var next = i + 1 < text.Length ? text[i + 1] : (char?)null;
                var endsHere = next switch
                {
                    null => true,
                    '"' or '\u201D' or '\'' or '\u2019' =>
                        i + 2 >= text.Length || text[i + 2] == ' ',
                    ' ' => !IsAbbreviation(current.ToString()) && StartsNewSentence(text.Substring(i + 2)),
                    _ => false
                };
                if (endsHere)
                {
                    var candidate = current.ToString().Trim();
                    if (candidate.Length > 0) result.Add(candidate);
                    current.Clear();
                }
            }
        }
        var tail = current.ToString().Trim();
        if (tail.Length > 0) result.Add(tail);
        return result;
    }

    private static bool IsAbbreviation(string candidate)
    {
        var lastWord = candidate.Split(' ').Last().Trim('.', '"', '\u201D', '\'', '\u2019');
        return Abbreviations.Contains(lastWord) && candidate.Length > 1;
    }

    private static bool StartsNewSentence(string rest)
    {
        if (rest.Length == 0) return true;
        var first = rest[0];
        return char.IsUpper(first) || char.IsDigit(first) ||
               first is '"' or '\u201C' or '(' or '[' or '\u2018' || char.IsWhiteSpace(first);
    }

    /// <summary>Builds the flattened, addressable sentence list for a document.</summary>
    public static SentenceIndex BuildSentenceIndex(TobiDocument document)
    {
        var sentences = new List<SentenceRef>();
        var global = 0;
        foreach (var flat in document.FlatParagraphs)
        {
            var parts = SplitSentences(flat.Text);
            for (var sentenceIndex = 0; sentenceIndex < parts.Count; sentenceIndex++)
            {
                sentences.Add(new SentenceRef(global++, flat.PageIndex, flat.ParagraphIndex,
                    sentenceIndex, parts[sentenceIndex]));
            }
        }
        return new SentenceIndex(sentences);
    }
}
