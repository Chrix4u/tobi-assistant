namespace TobiAssistant.Core.Braille;

/// <summary>Explicit, offline conversion for pasted text and Unicode Braille.</summary>
public sealed record BrailleConversion(string Output, string Status, BrailleTranslation? Translation)
{
    public bool CanExportBraille => Translation is { IsComplete: true };
}

public static class BrailleConverter
{
    public const int MaxCharacters = 50_000;

    public static BrailleConversion Convert(string input, BrailleMode mode, bool toPrint)
    {
        if (string.IsNullOrWhiteSpace(input)) throw new ArgumentException("Enter text or Unicode Braille first.");
        if (input.Length > MaxCharacters) throw new ArgumentException("Convert up to 50,000 characters at a time.");
        var translator = new BrailleTranslator();
        if (toPrint)
        {
            var max = mode == BrailleMode.UebGrade1 ? 0x283f : 0x28ff;
            if (input.Any(c => c != '\r' && c != '\n' && c != ' ' && (c < 0x2800 || c > max)))
                throw new ArgumentException("Enter Unicode Braille cells that match the selected code. Grade 1 does not accept dots 7 or 8.");
            var output = translator.BackTranslate(input.Replace(' ', '\u2800'), mode);
            return new(output, "Print preview. Verify the reading against the original Braille; contracted Braille is not supported.", null);
        }
        var translation = translator.Translate(input, mode);
        var status = translation.IsComplete
            ? $"Converted {translation.Cells.Count} cells. Ready to export."
            : "Incomplete preview. Export blocked because these characters have no mapping: " + string.Join(" ", translation.Unmapped);
        return new(translation.Unicode, status, translation);
    }
    public static BrailleConversion ConvertNative(string input, LiblouisTranslator engine, string table, bool toPrint)
    {
        if (string.IsNullOrWhiteSpace(input)) throw new ArgumentException("Enter text or Unicode Braille first.");
        if (input.Length > MaxCharacters) throw new ArgumentException("Convert up to 50,000 characters at a time.");
        if (toPrint)
            return new(engine.BackTranslate(input, table), $"Print preview from {engine.Name}. Review contractions and mathematical notation against the source.", null);
        var translation = engine.Translate(input, table);
        var status = translation.IsComplete
            ? $"{engine.Name}: {translation.Cells.Count} cells. Review before embossing; ready to export."
            : "Translation blocked because these characters are outside the validated repertoire: " + string.Join(" ", translation.Unmapped);
        return new(translation.Unicode, status, translation);
    }

}
