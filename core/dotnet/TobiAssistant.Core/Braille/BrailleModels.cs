namespace TobiAssistant.Core.Braille;

/// <summary>Braille code the translator produces.</summary>
public enum BrailleMode
{
    /// <summary>Unified English Braille Grade 1 (uncontracted, 6-dot literary).</summary>
    UebGrade1,
    /// <summary>North American Braille Computer Code (8-dot, one cell per ASCII character).</summary>
    Computer8Dot
}

/// <summary>Result of a forward translation.</summary>
public sealed class BrailleTranslation
{
    /// <summary>One mask per cell (bit 0 = dot 1 … bit 7 = dot 8).</summary>
    public required IReadOnlyList<int> Cells { get; init; }
    /// <summary>The cells as Unicode Braille Pattern characters (U+2800 + mask).</summary>
    public required string Unicode { get; init; }
    /// <summary>Print characters that have no Braille cell in this code (never silently dropped).</summary>
    public required IReadOnlyList<char> Unmapped { get; init; }
    /// <summary>True when every character was translated.</summary>
    public bool IsComplete => Unmapped.Count == 0;
    /// <summary>Index into <see cref="Cells"/> where each paragraph starts (first entry is 0).</summary>
    public IReadOnlyList<int> ParagraphStarts { get; init; } = Array.Empty<int>();
}

/// <summary>Text to Braille and back. Implementations: <see cref="BrailleTranslator"/> (pure,
/// always available offline) and <see cref="LiblouisTranslator"/> (optional native engine).</summary>
public interface IBrailleTranslator
{
    string Name { get; }
    BrailleTranslation Translate(string text, BrailleMode mode);
    /// <summary>Braille (Unicode Braille Pattern characters) back to print text.</summary>
    string BackTranslate(string brailleUnicode, BrailleMode mode);
}
