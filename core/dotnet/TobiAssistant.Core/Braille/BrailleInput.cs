using System.Text;
namespace TobiAssistant.Core.Braille;

/// <summary>Braille dots as bit flags (Dot1 = bit 0 … Dot8 = bit 7), the same numbering as cell masks.</summary>
[Flags]
public enum BrailleDot
{
    None = 0, Dot1 = 1, Dot2 = 2, Dot3 = 4, Dot4 = 8, Dot5 = 16, Dot6 = 32, Dot7 = 64, Dot8 = 128
}

/// <summary>
/// Six-key chord input buffer (TA-004). Keys are pressed together to "dot"
/// a cell and released to commit it — the conventional Perkins-style layout.
/// Platform adapters only report "dot N pressed / released" and "commit";
/// nothing here knows about keyboards or touch screens.
/// </summary>
public sealed class BrailleChordBuffer
{
    private int _mask;
    public int Mask => _mask;
    public bool IsEmpty => _mask == 0;

    public void Press(int dot)
    {
        if (dot is >= 1 and <= 8) _mask |= 1 << (dot - 1);
    }

    public void Release(int dot)
    {
        // Key-up must not remove the dot from the chord; the adapter commits on final key-up.
    }

    public int Take()
    {
        var m = _mask;
        Clear();
        return m;
    }

    public void Clear() => _mask = 0;
}

/// <summary>
/// The Braille editor's state machine: chords in, print text and cells out.
/// In UEB Grade 1 the typist uses real Braille mechanics — the number-sign
/// chord (dots 3-4-5-6) starts a number, the capital-sign chord (dot 6)
/// capitalises the next letter, a–j cells then stand for digits — so the
/// model tracks the same numeric / capital state as the translator.
/// <see cref="Text"/> is the print reading of what was typed;
/// <see cref="Cells"/> is exactly what was dotted.
/// </summary>
public sealed class BrailleEditorModel
{
    private enum CapState { None, Next, Word }


    private readonly StringBuilder _text = new();
    private readonly List<int> _cells = new();
    private readonly BrailleChordBuffer _chord = new();
    private bool _numeric;
    private CapState _caps;
    private bool _lastWasCapitalSign;

    public BrailleMode Mode { get; }
    public string Text => _text.ToString();
    public IReadOnlyList<int> Cells => _cells;
    public BrailleChordBuffer Chord => _chord;

    /// <summary>Raised with the print reading of each committed cell group ("" for indicators).</summary>
    public event Action<string>? CharacterCommitted;

    public BrailleEditorModel(BrailleMode mode = BrailleMode.UebGrade1) => Mode = mode;

    public void PressDot(int dot) => _chord.Press(dot);
    public void ReleaseDot(int dot) => _chord.Release(dot);

    /// <summary>Commits the current chord. An empty chord is a space.</summary>
    public string Commit()
    {
        var mask = _chord.Take();
        string print;
        if (mask == 0)
        {
            _numeric = false;
            _caps = CapState.None;
            _lastWasCapitalSign = false;
            print = " ";
        }
        else if (Mode == BrailleMode.Computer8Dot)
        {
            print = ReverseComputer(mask)?.ToString() ?? "?";
        }
        else print = CommitLiterary(mask);
        _cells.Add(mask);
        _text.Append(print);
        CharacterCommitted?.Invoke(print);
        return print;
    }

    private string CommitLiterary(int mask)
    {
        if (mask == BrailleTranslator.NumberSign) { _numeric = true; _caps = CapState.None; _lastWasCapitalSign = false; return ""; }
        if (mask == BrailleTranslator.CapitalSign)
        {
            _caps = _lastWasCapitalSign ? CapState.Word : CapState.Next;
            _numeric = false;
            _lastWasCapitalSign = true;
            return "";
        }
        if (mask == BrailleTranslator.CapTerminatorSecond && _lastWasCapitalSign)
        {
            _caps = CapState.None; _lastWasCapitalSign = false; return "";
        }
        if (mask == BrailleTranslator.LetterIndicator) { _numeric = false; _caps = CapState.None; _lastWasCapitalSign = false; return ""; }
        _lastWasCapitalSign = false;

        if (_numeric && DigitOf(mask) is { } digit) return digit.ToString();
        _numeric = false;
        var print = LetterOrSymbol(mask);
        if (print == null) return "";
        var c = print.Value;
        if (char.IsLetter(c) && _caps != CapState.None) c = char.ToUpperInvariant(c);
        if (_caps == CapState.Next) _caps = CapState.None;
        else if (_caps == CapState.Word && !char.IsLetter(c)) _caps = CapState.None;
        return c.ToString();
    }

    public void Backspace()
    {
        if (_cells.Count == 0) return;
        _cells.RemoveAt(_cells.Count - 1);
        // The print text is re-derived from the remaining cells (indicators produce no print).
        RebuildText();
    }

    public void Clear()
    {
        _text.Clear(); _cells.Clear(); _chord.Clear();
        _numeric = false; _caps = CapState.None; _lastWasCapitalSign = false;
    }

    /// <summary>The print text translated as a whole — the Braille a reader would see for this text.</summary>
    public BrailleTranslation BrailleOfText()
    {
        return new BrailleTranslator().Translate(_text.ToString(), Mode);
    }

    /// <summary>Export precisely the cells entered, not an inferred print re-translation.</summary>
    public BrailleTranslation TypedTranslation() => new()
    {
        Cells = _cells.ToArray(), Unicode = new string(_cells.Select(BrailleTranslator.ToUnicode).ToArray()),
        Unmapped = Array.Empty<char>(), ParagraphStarts = new[] { 0 }
    };

    private void RebuildText()
    {
        var cells = _cells.ToArray();
        _text.Clear();
        _numeric = false; _caps = CapState.None; _lastWasCapitalSign = false;
        foreach (var m in cells)
        {
            string p;
            if (m == 0) { _numeric = false; _caps = CapState.None; _lastWasCapitalSign = false; p = " "; }
            else p = Mode == BrailleMode.Computer8Dot ? (ReverseComputer(m)?.ToString() ?? "?") : CommitLiterary(m);
            _text.Append(p);
        }
    }

    private static char? DigitOf(int mask)
    {
        for (var d = 0; d < 10; d++)
            if (mask == BrailleTranslator.DigitCells[d]) return (char)('0' + d);
        return null;
    }

    private static char? LetterOrSymbol(int mask)
    {
        char? symbol = null;
        foreach (var (c, seq) in BrailleTables.UebGrade1)
        {
            if (seq.Length != 1 || seq[0] != mask) continue;
            if (char.IsAsciiLetter(c) && !char.IsUpper(c)) return c;
            if (symbol == null && char.IsAscii(c) && c != ' ') symbol = c;
        }
        return symbol;
    }

    private static char? ReverseComputer(int mask)
    {
        foreach (var (c, seq) in BrailleTables.Computer8Dot)
            if (seq.Length == 1 && seq[0] == mask) return c;
        return null;
    }
}

/// <summary>Physical key → dot mapping for the Windows six-key editor (Perkins layout).</summary>
public static class BrailleKeyboard
{
    /// <summary>F D S = dots 1 2 3 (left hand), J K L = dots 4 5 6 (right hand), A = dot 7, ; = dot 8.</summary>
    public static int DotForKey(char key) => char.ToLowerInvariant(key) switch
    {
        'f' => 1, 'd' => 2, 's' => 3,
        'j' => 4, 'k' => 5, 'l' => 6,
        'a' => 7, ';' => 8,
        _ => 0
    };
}
