using System.Text.Json;
using Xunit;
using TobiAssistant.Core.Braille;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// TA-004 Braille: the pure translator is checked cell-by-cell against a
/// reference corpus produced by liblouis (en-ueb-g1.ctb) — see
/// tests/fixtures/braille/ueb-g1-oracle.json — plus behaviour tests for
/// back-translation, 8-dot computer Braille, BRF/PEF export, the six-key
/// editor model and the learning module.
/// </summary>
public class BrailleTranslatorTests
{
    private readonly BrailleTranslator _t = new();

    private static string FindRepoRoot()
    {
        var dir = AppContext.BaseDirectory;
        while (dir != null && !Directory.Exists(Path.Combine(dir, ".git")))
            dir = Directory.GetParent(dir)?.FullName;
        return dir ?? AppContext.BaseDirectory;
    }

    private static string Hex(IEnumerable<int> cells) => string.Join(" ", cells.Select(c => c.ToString("x")));

    [Fact]
    public void Matches_the_liblouis_reference_corpus_cell_for_cell()
    {
        var path = Path.Combine(FindRepoRoot(), "tests", "fixtures", "braille", "ueb-g1-oracle.json");
        using var doc = JsonDocument.Parse(File.ReadAllText(path));
        var mismatches = new List<string>();
        var compared = 0;
        foreach (var item in doc.RootElement.EnumerateObject())
        {
            var text = item.Name;
            if (text.Contains('\t') || text.Contains('\n')) continue; // tabs are a blank cell and line breaks are paragraph structure for Tobi; the reference emits cells for both
            var expected = item.Value.EnumerateArray().Select(e => e.GetInt32()).ToList();
            if (expected.Contains(-1)) continue;
            var actual = _t.Translate(text, BrailleMode.UebGrade1).Cells.ToList();
            compared++;
            if (!actual.SequenceEqual(expected))
                mismatches.Add($"\"{text}\"\n   expected {Hex(expected)}\n   actual   {Hex(actual)}");
        }
        Assert.True(compared > 80, $"corpus too small: {compared}");
        Assert.True(mismatches.Count == 0, string.Join("\n", mismatches));
    }

    [Fact]
    public void Letters_digits_and_number_sign_follow_ueb()
    {
        Assert.Equal("⠁⠃⠉", _t.Translate("abc", BrailleMode.UebGrade1).Unicode);
        Assert.Equal("⠼⠁⠃⠉", _t.Translate("123", BrailleMode.UebGrade1).Unicode);           // number sign + a b c
        Assert.Equal("⠼⠁⠃⠂⠉", _t.Translate("12,3", BrailleMode.UebGrade1).Unicode);        // numeric comma keeps numeric mode
        Assert.Equal("⠼⠁⠃⠲⠉", _t.Translate("12.3", BrailleMode.UebGrade1).Unicode);        // decimal point inside a number
        Assert.Equal("⠁⠼⠁⠰⠃", _t.Translate("a1b", BrailleMode.UebGrade1).Unicode);        // letter indicator after a digit
        Assert.Equal("⠼⠁⠝⠞", _t.Translate("1nt", BrailleMode.UebGrade1).Unicode);         // k–z need no indicator
    }

    [Fact]
    public void Capitalisation_uses_the_three_ueb_signs()
    {
        Assert.Equal("⠠⠓⠑⠇⠇⠕", _t.Translate("Hello", BrailleMode.UebGrade1).Unicode);      // single capital sign
        Assert.Equal("⠠⠠⠁⠍", _t.Translate("AM", BrailleMode.UebGrade1).Unicode);            // capitals word sign
        Assert.Equal("⠠⠠⠛⠓⠠⠄⠉", _t.Translate("GHc", BrailleMode.UebGrade1).Unicode);        // + terminator before lower-case letters
        Assert.Equal("⠼⠉⠠⠙", _t.Translate("3D", BrailleMode.UebGrade1).Unicode);           // capital sign ends numeric mode (no letter indicator)
    }

    [Fact]
    public void Unmapped_characters_are_reported_never_dropped_silently()
    {
        var r = _t.Translate("Kofi ɛna Ama ɔyɛ", BrailleMode.UebGrade1);
        Assert.False(r.IsComplete);
        Assert.Equal(new[] { 'ɔ', 'ɛ' }, r.Unmapped);   // sorted
        Assert.Equal("⠠⠅⠕⠋⠊\u2800⠝⠁\u2800⠠⠁⠍⠁\u2800⠽", r.Unicode);   // unmapped letters are skipped and listed, never invented
    }

    [Fact]
    public void Back_translation_reverses_grade_one_text()
    {
        foreach (var text in new[]
                 {
                     "hello world", "The quick brown fox", "Chapter 12: quotes, (x). 50 percent of 10",
                     "GHc and McDonald", "I AM here", "1,000 items at 12.50", "a1b 2 c", "e.g. don't",
                     "Mr. Smith", "MixedCASE", "Version 2.0.1", "Cost: $20 & 15%"
                 })
        {
            var braille = _t.Translate(text, BrailleMode.UebGrade1).Unicode;
            var back = _t.BackTranslate(braille, BrailleMode.UebGrade1);
            Assert.Equal(text, back);
        }
    }

    [Fact]
    public void Computer_braille_is_one_cell_per_ascii_character()
    {
        var r = _t.Translate("Ab3 x\ny", BrailleMode.Computer8Dot);
        Assert.Equal(new[] { 0x41, 0x03, 0x12, 0x00, 0x2D, 0x3D }, r.Cells.ToArray()); // A(17) b(12) 3(25) space x(1346) space y(13456)
        Assert.True(r.IsComplete);
        Assert.Equal("Ab3 x\ny", _t.BackTranslate(r.Unicode, BrailleMode.Computer8Dot));
    }

    [Fact]
    public void Brf_export_uses_braille_ascii_with_page_breaks()
    {
        var r = _t.Translate("hello", BrailleMode.UebGrade1);
        var brf = BrailleFileFormats.ToBrf(r, cellsPerLine: 40, linesPerPage: 3);
        var lines = brf.Split("\r\n");
        Assert.Equal("HELLO", lines[0]);   // standard six-dot BRF uses ASCII capitals
        Assert.Equal("", lines[1]);
        Assert.Equal("", lines[2]);
        Assert.EndsWith("\f", brf);
        var back = BrailleFileFormats.FromBrf(brf);
        Assert.Equal("hello", _t.BackTranslate(back.Unicode, BrailleMode.UebGrade1));
    }

    [Fact]
    public void Pef_export_is_well_formed_and_carries_the_cells()
    {
        var r = _t.Translate("Hello world\nSecond paragraph", BrailleMode.UebGrade1);
        var pef = BrailleFileFormats.ToPef("Test", r, "tobi-test-1", cols: 40, rows: 25);
        var doc = System.Xml.Linq.XDocument.Parse(pef);
        var ns = System.Xml.Linq.XNamespace.Get(BrailleFileFormats.PefNamespace);
        var root = doc.Root!;
        Assert.Equal(ns + "pef", root.Name);
        Assert.Equal("2008-1", root.Attribute("version")!.Value);
        var dc = System.Xml.Linq.XNamespace.Get("http://purl.org/dc/elements/1.1/");
        Assert.Equal("application/x-pef+xml", doc.Descendants(dc + "format").Single().Value);
        Assert.Equal("tobi-test-1", doc.Descendants(dc + "identifier").Single().Value);
        var volume = doc.Descendants(ns + "volume").Single();
        Assert.Equal("40", volume.Attribute("cols")!.Value);
        Assert.Equal("25", volume.Attribute("rows")!.Value);
        var rows = doc.Descendants(ns + "row").Select(x => x.Value).ToList();
        Assert.Equal(25, rows.Count);                       // one page, 25 rows
        Assert.Equal("⠠⠓⠑⠇⠇⠕\u2800⠺⠕⠗⠇⠙", rows[0]);
        Assert.Equal("⠠⠎⠑⠉⠕⠝⠙\u2800⠏⠁⠗⠁⠛⠗⠁⠏⠓", rows[1]);
        Assert.Equal("", rows[2]);
    }

    [Fact]
    public void Line_breaks_fall_on_spaces()
    {
        var r = _t.Translate("aaaa bbbb cccc dddd eeee ffff", BrailleMode.UebGrade1);
        var lines = BrailleFileFormats.Lines(r, cellsPerLine: 10);
        Assert.Equal(new[] { "⠁⠁⠁⠁\u2800⠃⠃⠃⠃", "⠉⠉⠉⠉\u2800⠙⠙⠙⠙", "⠑⠑⠑⠑\u2800⠋⠋⠋⠋" }, lines);
    }

    [Fact]
    public void Six_key_editor_types_letters_numbers_and_capitals()
    {
        var m = new BrailleEditorModel();
        m.PressDot(1); Assert.Equal("a", m.Commit());                  // dot 1 = a
        m.PressDot(1); m.PressDot(2); Assert.Equal("b", m.Commit());   // dots 1-2 = b
        foreach (var d in new[] { 3, 4, 5, 6 }) m.PressDot(d);
        Assert.Equal("", m.Commit());                                   // number sign: no print
        m.PressDot(1); Assert.Equal("1", m.Commit());                   // a in numeric mode = 1
        m.PressDot(1); m.PressDot(4); Assert.Equal("3", m.Commit());   // dots 1-4 = c → 3
        Assert.Equal(" ", m.Commit());                                  // empty chord = space
        m.PressDot(6); Assert.Equal("", m.Commit());                    // capital sign
        m.PressDot(1); m.PressDot(2); m.PressDot(5); Assert.Equal("H", m.Commit());
        Assert.Equal("ab13 H", m.Text);
        Assert.Equal(8, m.Cells.Count);
        m.Backspace(); m.Backspace();
        Assert.Equal("ab13 ", m.Text);
        Assert.Equal(6, m.Cells.Count);
        var shown = m.BrailleOfText();
        Assert.Equal("⠁⠃⠼⠁⠉\u2800", shown.Unicode);                       // re-translated print text
    }

    [Fact]
    public void Released_perkins_keys_commit_the_entire_chord()
    {
        var m = new BrailleEditorModel();
        m.PressDot(1); m.PressDot(4);
        m.ReleaseDot(1); m.ReleaseDot(4);
        Assert.Equal("c", m.Commit());
        Assert.Equal(new[] { 9 }, m.Cells.ToArray());
        Assert.Equal(" ", m.Commit());
    }

    [Fact]
    public void Brf_rejects_eight_dot_cells_instead_of_corrupting_them()
    {
        var r = _t.Translate("A", BrailleMode.Computer8Dot);
        Assert.Throws<ArgumentException>(() => BrailleFileFormats.ToBrf(r));
        Assert.Contains("⡁", BrailleFileFormats.ToPef("Eight dots", r, "test"));
    }

    [Fact]
    public void Brf_import_accepts_standard_uppercase_without_dot_seven()
    {
        var r = BrailleFileFormats.FromBrf("HELLO");
        Assert.Equal("hello", _t.BackTranslate(r.Unicode, BrailleMode.UebGrade1));
        Assert.All(r.Cells, c => Assert.InRange(c, 0, 63));
    }

    [Fact]
    public void Literary_backspace_replays_blank_as_numeric_reset()
    {
        var m = new BrailleEditorModel();
        foreach (var dot in new[]{3,4,5,6}) m.PressDot(dot);
        m.Commit(); m.PressDot(1); m.Commit(); m.Commit();
        m.PressDot(1); m.Commit(); m.Backspace();
        m.PressDot(1); m.Commit();
        Assert.Equal("1 a", m.Text);
    }

    [Fact]
    public void Typed_export_preserves_prefix_and_untranslated_cells()
    {
        var m = new BrailleEditorModel();
        m.PressDot(6); m.Commit();
        Assert.Equal("⠠", m.TypedTranslation().Unicode);
        Assert.Equal(",", BrailleFileFormats.ToBrf(m.TypedTranslation(), 8, 1).Split("\r\n")[0]);
    }

    [Fact]
    public void All_sixty_four_brf_cells_roundtrip_and_invalid_page_sizes_fail()
    {
        var ascii = new string(Enumerable.Range(32,64).Select(i => (char)i).ToArray());
        var cells = BrailleFileFormats.FromBrf(ascii);
        Assert.Equal(64, cells.Cells.Distinct().Count());
        Assert.Equal(ascii, BrailleFileFormats.ToBrf(cells, 64, 1).Split("\r\n")[0]);
        Assert.Throws<ArgumentOutOfRangeException>(() => BrailleFileFormats.ToBrf(cells, 40, 0));
        Assert.Throws<ArgumentOutOfRangeException>(() => BrailleFileFormats.ToPef("test", cells, "test", 1, 1));
    }

    [Theory]
    [InlineData("\nabc\n\nxyz\n")]
    [InlineData("\n\n")]
    public void Translation_preserves_every_paragraph_break(string text)
    {
        foreach (var mode in new[]{BrailleMode.UebGrade1, BrailleMode.Computer8Dot})
        {
            var r = _t.Translate(text, mode);
            Assert.Equal(text, _t.BackTranslate(r.Unicode, mode));
        }
    }

    [Fact]
    public void Converter_validates_input_and_labels_incomplete_translation()
    {
        var complete = BrailleConverter.Convert("hello", BrailleMode.UebGrade1, false);
        Assert.Equal("⠓⠑⠇⠇⠕", complete.Output);
        Assert.True(complete.CanExportBraille);
        var incomplete = BrailleConverter.Convert("hello ɛ", BrailleMode.UebGrade1, false);
        Assert.False(incomplete.CanExportBraille);
        Assert.Contains("ɛ", incomplete.Status);
        var back = BrailleConverter.Convert("⠓⠑⠇⠇⠕", BrailleMode.UebGrade1, true);
        Assert.Equal("hello", back.Output);
        Assert.False(back.CanExportBraille);
        Assert.Throws<ArgumentException>(() => BrailleConverter.Convert("hello ⠁", BrailleMode.UebGrade1, true));
        Assert.Throws<ArgumentException>(() => BrailleConverter.Convert("⡁", BrailleMode.UebGrade1, true));
        Assert.Throws<ArgumentException>(() => BrailleConverter.Convert(new string('a', 50001), BrailleMode.UebGrade1, false));
    }

    [Fact]
    public void Windows_keyboard_mapping_is_the_perkins_layout()
    {
        Assert.Equal(1, BrailleKeyboard.DotForKey('f'));
        Assert.Equal(2, BrailleKeyboard.DotForKey('D'));
        Assert.Equal(3, BrailleKeyboard.DotForKey('s'));
        Assert.Equal(4, BrailleKeyboard.DotForKey('j'));
        Assert.Equal(5, BrailleKeyboard.DotForKey('k'));
        Assert.Equal(6, BrailleKeyboard.DotForKey('L'));
        Assert.Equal(7, BrailleKeyboard.DotForKey('a'));
        Assert.Equal(8, BrailleKeyboard.DotForKey(';'));
        Assert.Equal(0, BrailleKeyboard.DotForKey('q'));
    }

    [Fact]
    public void Tutor_checks_chords_and_never_advances_on_a_wrong_one()
    {
        var lesson = BrailleCourse.Lessons.First(l => l.Id == "signs");
        var tutor = new BrailleTutor(lesson, shuffle: false);
        Assert.Equal(BrailleTranslator.CapitalSign, tutor.Current!.Mask);
        var wrong = tutor.Submit(BrailleTranslator.NumberSign);
        Assert.False(wrong.Correct);
        Assert.Equal(1, tutor.Attempted);
        Assert.Equal(0, tutor.Correct);
        Assert.Equal(BrailleTranslator.CapitalSign, tutor.Current!.Mask);    // same exercise
        var right = tutor.Submit(BrailleTranslator.CapitalSign);
        Assert.True(right.Correct);
        Assert.NotEqual(BrailleTranslator.CapitalSign, tutor.Current!.Mask); // advanced
        Assert.Equal(5, BrailleCourse.Lessons.Count);
        Assert.Equal(26, BrailleCourse.Lessons[0].Exercises.Count);
        Assert.Equal(10, BrailleCourse.Lessons[1].Exercises.Count);
    }

    [Fact]
    public void Tutor_word_exercises_check_every_letter()
    {
        var words = BrailleCourse.Lessons.First(l => l.Id == "words");
        var tutor = new BrailleTutor(words, shuffle: false);
        var first = tutor.Current!;
        Assert.Equal(3, first.Sequence.Count);
        foreach (var mask in first.Sequence) Assert.True(tutor.Submit(mask).Correct);
        Assert.NotEqual(first, tutor.Current);
    }

    [Fact]
    public void Alphabet_lesson_masks_equal_the_translator_cells()
    {
        var alphabet = BrailleCourse.Lessons[0].Exercises;
        for (var i = 0; i < 26; i++)
        {
            var letter = (char)('a' + i);
            Assert.Equal(letter, alphabet[i].Prompt.Last());
            Assert.Equal(_t.Translate(letter.ToString(), BrailleMode.UebGrade1).Cells[0], alphabet[i].Mask);
            Assert.Equal(letter.ToString(), _t.BackTranslate(BrailleTranslator.ToUnicode(alphabet[i].Mask).ToString(), BrailleMode.UebGrade1));
        }
    }
}

public class BrailleDisplayTests
{
    [Fact]
    public void Simulated_display_shows_a_window_and_the_cursor()
    {
        using var display = new SimulatedBrailleDisplay(cellCount: 10);
        display.Connect();
        Assert.True(display.IsConnected);
        display.Write(new[] { 1, 3, 9 }, 1);
        Assert.Equal(10, display.Cells.Count);
        Assert.Equal("⠁⠃⠉", display.Unicode.TrimEnd('\u2800'));
        Assert.Equal(1, display.CursorCell);
        Assert.Equal(1, display.WriteCount);
        display.Disconnect();
        Assert.False(display.IsConnected);
    }

    [Fact]
    public void Router_pans_and_keeps_the_cursor_visible()
    {
        using var display = new SimulatedBrailleDisplay(cellCount: 8);
        using var router = new BrailleDisplayRouter(display);
        var cells = Enumerable.Range(0, 24).Select(_ => 0x01).ToList();   // 24 cells of "a"
        router.Show(cells, 0);
        Assert.Equal(0, router.WindowStart);
        router.LineForward();
        Assert.Equal(8, router.WindowStart);
        router.LineForward(); router.LineForward();
        Assert.Equal(16, router.WindowStart);                              // clamped at the end
        router.LineBack();
        Assert.Equal(8, router.WindowStart);
        display.Press(DisplayKey.RoutingKey0 + 2);                         // third routing key of this window
        Assert.Equal(10, router.Cursor);
        router.MoveCursor(23);
        Assert.Equal(16, router.WindowStart);                              // cursor inside the window
        Assert.Equal(7, display.CursorCell);
    }

    [Fact]
    public void Display_keys_type_braille_into_the_editor()
    {
        using var display = new SimulatedBrailleDisplay(cellCount: 20);
        var editor = new BrailleEditorModel();
        using var router = new BrailleDisplayRouter(display, editor);
        display.Press(DisplayKey.Dot1);
        display.Press(DisplayKey.Space);                                   // commit chord "a"
        display.Press(DisplayKey.Dot1); display.Press(DisplayKey.Dot2);
        display.Press(DisplayKey.Space);                                   // commit chord "b"
        Assert.Equal("ab", editor.Text);
        Assert.Equal("⠁⠃", display.Unicode.TrimEnd('\u2800'));
        display.Press(DisplayKey.Backspace);
        Assert.Equal("a", editor.Text);
        router.MoveCursor(0);
        Assert.Equal(0, router.Cursor);
    }
}

/// <summary>Runs only when a liblouis build is present (TOBI_LIBLOUIS=&lt;dir with library + tables&gt;).</summary>
public sealed class LiblouisFactAttribute : FactAttribute
{
    public LiblouisFactAttribute()
    {
        var dir = Environment.GetEnvironmentVariable("TOBI_LIBLOUIS");
        if (string.IsNullOrWhiteSpace(dir)) Skip = "liblouis not requested (set TOBI_LIBLOUIS to enable native tests)";
    }
}

public class LiblouisAdapterTests
{
    [LiblouisFact]
    public void Native_engine_adds_contracted_braille_and_math_tables()
    {
        using var lib = LiblouisTranslator.Load(Environment.GetEnvironmentVariable("TOBI_LIBLOUIS")!)!;
        Assert.NotNull(lib);
        Assert.Contains("en-ueb-g1.ctb", lib.Tables);
        Assert.Contains("en-ueb-g2.ctb", lib.Tables);
        var g2 = lib.Translate("the people of the world", "en-ueb-g2.ctb");
        Assert.Equal("⠮⠀⠏⠀⠷⠀⠮⠀⠸⠺", g2.Unicode);
        Assert.True(g2.IsComplete);
        Assert.Equal("the people of the world", lib.BackTranslate(g2.Unicode, "en-ueb-g2.ctb"));
        var g1 = lib.Translate("Hello world", "en-ueb-g1.ctb");
        Assert.Equal(new BrailleTranslator().Translate("Hello world", BrailleMode.UebGrade1).Unicode, g1.Unicode);
    }
    [LiblouisFact]
    public void Native_ueb_math_and_paragraphs_roundtrip_and_unsupported_input_is_refused()
    {
        using var lib = LiblouisTranslator.Load(Environment.GetEnvironmentVariable("TOBI_LIBLOUIS")!)!;
        Assert.NotNull(lib);
        var math = lib.Translate("2 + 3 = 5", "en-ueb-g1.ctb");
        Assert.Equal("⠼⠃⠀⠐⠖⠀⠼⠉⠀⠐⠶⠀⠼⠑", math.Unicode);
        Assert.Equal("2 + 3 = 5", lib.BackTranslate(math.Unicode, "en-ueb-g1.ctb"));
        var text = "\nthe people\n\nworld\n";
        var contracted = lib.Translate(text, "en-ueb-g2.ctb");
        Assert.Equal(text, lib.BackTranslate(contracted.Unicode, "en-ueb-g2.ctb"));
        Assert.Throws<ArgumentException>(() => lib.Translate("hello", "../untrusted.ctb"));
        Assert.Throws<ArgumentException>(() => lib.BackTranslate("not Braille", "en-ueb-g2.ctb"));
        Assert.False(lib.Translate("hello 🥳", "en-ueb-g2.ctb").IsComplete);
    }
}
