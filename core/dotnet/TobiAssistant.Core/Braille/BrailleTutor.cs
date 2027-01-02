namespace TobiAssistant.Core.Braille;

/// <summary>One typing exercise: show <see cref="Prompt"/>, the learner dots <see cref="Mask"/>.</summary>
public sealed record BrailleExercise(string Prompt, int Mask, string Hint, IReadOnlyList<int>? Masks = null)
{
    public IReadOnlyList<int> Sequence => Masks ?? new[] { Mask };
}

public sealed record BrailleLesson(string Id, string Title, string Introduction, IReadOnlyList<BrailleExercise> Exercises);

/// <summary>
/// Braille learning module (TA-004 "learning module"). The course is built from
/// the same tables as the translator, so what the learner types is checked
/// against the very dot patterns the translator produces. Scoring is per
/// exercise and the tutor never advances on a wrong chord: it repeats the hint.
/// </summary>
public static class BrailleCourse
{
    public static IReadOnlyList<BrailleLesson> Lessons { get; } = Build();

    private static IReadOnlyList<BrailleLesson> Build()
    {
        var letters = "abcdefghijklmnopqrstuvwxyz".Select(c => new BrailleExercise(
            $"Type the letter {c}", BrailleTables.UebGrade1[c][0], $"letter {c}")).ToList();

        var numbers = Enumerable.Range(0, 10).Select(d => new BrailleExercise(
            $"Type the digit {d}", DigitMask(d), $"digit {d} — the number sign comes first when you write it in text")).ToList();

        var punctuation = ".,;:!?-'\"()/".Select(c => new BrailleExercise(
            $"Type the symbol {Description(c)}", BrailleTables.UebGrade1[c][0], Description(c))).ToList();

        var signs = new List<BrailleExercise>
        {
            new("Type the capital sign", BrailleTranslator.CapitalSign, "capital sign — dot 6"),
            new("Type the number sign", BrailleTranslator.NumberSign, "number sign — dots 3 4 5 6"),
            new("Type the letter indicator", BrailleTranslator.LetterIndicator, "letter indicator — dots 5 6"),
        };

        var words = new List<BrailleExercise>();
        foreach (var w in new[] { "cat", "dog", "the", "and", "ghana", "tobi", "accra", "read", "write", "book" })
        {
            var cells = new BrailleTranslator().Translate(w, BrailleMode.UebGrade1).Cells;
            words.Add(new BrailleExercise($"Type the word {w} — one chord per letter", cells[0], $"word {w} — {cells.Count} letters", cells));
        }

        return new List<BrailleLesson>
        {
            new("alphabet", "The alphabet", "Every letter is one cell. Learn the first ten letters (a–j): every other sign is built from them.", letters),
            new("numbers", "Numbers", "Digits use the same cells as a–j. In text the number sign (dots 3 4 5 6) comes first.", numbers),
            new("punctuation", "Punctuation", "Full stop, comma, question mark and friends.", punctuation),
            new("signs", "Signs", "Three signs do the work of capital letters, numbers and letters after numbers.", signs),
            new("words", "Words", "Put letters together. Dot each cell, release, then the next.", words),
        };
    }

    public static int DigitMask(int digit) => new[] { 0x1A, 0x01, 0x03, 0x05, 0x09, 0x11, 0x19, 0x21, 0x25, 0x29 }[digit];

    private static string Description(char c) => c switch
    {
        '.' => "full stop", ',' => "comma", ';' => "semicolon", ':' => "colon", '!' => "exclamation mark", '?' => "question mark",
        '-' => "hyphen", '\'' => "apostrophe", '"' => "quotation marks", '(' => "opening parenthesis", ')' => "closing parenthesis",
        '/' => "slash", _ => c.ToString()
    };
}

/// <summary>Drives one practice session over a lesson.</summary>
public sealed class BrailleTutor
{
    private readonly Random _random = new(17);
    private readonly List<BrailleExercise> _queue;
    private int _index;
    private int _position; // progress inside a multi-cell exercise

    public BrailleLesson Lesson { get; }
    public int Attempted { get; private set; }
    public int Correct { get; private set; }
    public bool Finished => _index >= _queue.Count;
    public BrailleExercise? Current => _index < _queue.Count ? _queue[_index] : null;

    public BrailleTutor(BrailleLesson lesson, bool shuffle = true)
    {
        Lesson = lesson;
        _queue = lesson.Exercises.ToList();
        if (shuffle) Shuffle(_queue);
    }

    /// <summary>Checks a dotted chord. Correct chords advance; wrong ones keep the exercise and return the hint.</summary>
    public TutorResult Submit(int mask)
    {
        if (Current is not { } ex) return new TutorResult(false, true, "Lesson complete.", 0, 0);
        Attempted++;
        var ok = mask == ex.Sequence[Math.Min(_position, ex.Sequence.Count - 1)];
        if (ok)
        {
            Correct++;
            _position++;
            if (_position >= ex.Sequence.Count) { _index++; _position = 0; }
        }
        var done = _position >= ex.Sequence.Count || _index >= _queue.Count;
        var message = ok
            ? done ? $"Correct. {ex.Prompt.Replace("Type", "Typed")}." : $"Correct — {_position} of {ex.Sequence.Count}. Next."
            : $"Not yet. {ex.Hint}. Try again.";
        return new TutorResult(ok, Finished, message, Correct, Attempted);
    }

    public void Skip() { if (_index < _queue.Count) { _index++; _position = 0; } }

    private void Shuffle<T>(List<T> list)
    {
        for (var i = list.Count - 1; i > 0; i--)
        {
            var j = _random.Next(i + 1);
            (list[i], list[j]) = (list[j], list[i]);
        }
    }
}

public sealed record TutorResult(bool Correct, bool LessonFinished, string Message, int CorrectCount, int Attempted);
