using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using Microsoft.Win32;
using TobiAssistant.Core.Braille;
using TobiAssistant.Windows.Services;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// TA-004/TA-005 Braille on Windows: six-key Perkins-style input, the UEB
/// Grade 1 / computer-Braille translator, BRF and PEF export, batch
/// conversion of the library, the learning module and a simulated Braille
/// display. Every decision is made by the shared core; this class only
/// routes keys and renders results.
/// </summary>
public partial class BrailleView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;
    private BrailleEditorModel _editor = new();
    private readonly Dictionary<int, int> _heldDots = new(); // virtual key -> dot
    private readonly SimulatedBrailleDisplay _display = new(cellCount: 20);
    private BrailleDisplayRouter? _router;
    private BrailleTutor? _tutor;
    private int _learnChord;
    private LiblouisTranslator? _liblouis;

    public BrailleView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        ModeBox.SelectedIndex = 0;
        RebuildEditor();
        LessonBox.ItemsSource = BrailleCourse.Lessons.Select(l => l.Title).ToList();
        LessonBox.SelectedIndex = 0;
        BuildDotButtons();
        PreviewKeyDown += OnPreviewKeyDown;
        PreviewKeyUp += OnPreviewKeyUp;
        KeyboardEntry.LostKeyboardFocus += (_, _) => { _heldDots.Clear(); _editor.Chord.Clear(); Refresh(); };
        LearnKeyboardEntry.LostKeyboardFocus += (_, _) => { _learnChord = 0; LearnBraille.Text = ""; };
        _liblouis = LiblouisTranslator.LoadDefault();
        if (_liblouis != null)
            foreach (var table in LiblouisTranslator.KnownTables.Where(t => _liblouis.Tables.Contains(t.File)))
                ConvertMode.Items.Add(new ComboBoxItem { Content = table.Label, Tag = table.File });
        EngineNote.Text = _liblouis != null
            ? _liblouis.Name + " is available in Convert for contracted Grade 2 and UEB linear maths. No network needed. The chord editor remains the built-in Grade 1/eight-dot editor."
            : "The Liblouis engine is unavailable. Built-in Grade 1 and eight-dot Braille remain available; no contracted output is simulated.";
        Unloaded += (_, _) => { _liblouis?.Dispose(); _liblouis = null; };
        Refresh();
        _window.SetStatus("Braille. Write with F D S J K L as dots 1 to 6, or switch to the Learn tab.", speak: false);
        Focus();
    }

    // ------------------------------------------------------------------ rendering

    private BrailleMode Mode => ModeBox.SelectedIndex == 1 ? BrailleMode.Computer8Dot : BrailleMode.UebGrade1;

    private void Refresh()
    {
        var cells = _editor.Cells.ToList();
        if (!_editor.Chord.IsEmpty) cells.Add(_editor.Chord.Mask);
        TypedBraille.Text = cells.Count == 0 ? "" : new string(cells.Select(BrailleTranslator.ToUnicode).ToArray());
        PrintText.Text = _editor.Text.Length == 0 ? "" : "Print: " + _editor.Text;
        var translation = _editor.BrailleOfText();
        UnmappedText.Text = translation.IsComplete ? "" : "No Braille cell yet for: " + string.Join(" ", translation.Unmapped) + " (left out, not invented)";
        foreach (var b in DotButtons.Children.OfType<Button>())
        {
            var dot = (int)b.Tag;
            var down = _heldDots.ContainsValue(dot) || (_editor.Chord.Mask & (1 << (dot - 1))) != 0;
            b.Background = down ? SystemColors.HighlightBrush : SystemColors.ControlBrush;
            b.Foreground = down ? SystemColors.HighlightTextBrush : SystemColors.ControlTextBrush;
            b.FontWeight = down ? FontWeights.Bold : FontWeights.Normal;
            AutomationProperties.SetItemStatus(b, down ? "pressed" : "");
        }
        _router?.Show(cells, cells.Count);
    }

    private void BuildDotButtons()
    {
        for (var dot = 1; dot <= 8; dot++)
        {
            var d = dot;
            var key = dot switch { 1 => "F", 2 => "D", 3 => "S", 4 => "J", 5 => "K", 6 => "L", 7 => "A", _ => ";" };
            var b = new Button
            {
                Content = $"{d}\n{key}",
                MinHeight = 72,
                Margin = new Thickness(2),
                FontSize = 18,
                Tag = dot,
            };
            AutomationProperties.SetName(b, $"Braille dot {d}, key {key}");
            b.Click += (_, _) =>
            {
                var mask = _editor.Chord.Mask ^ (1 << (d - 1));
                _editor.Chord.Clear();
                for (int bit = 1; bit <= 8; bit++)
                    if ((mask & (1 << (bit - 1))) != 0) _editor.PressDot(bit);
                Refresh();
            };
            DotButtons.Children.Add(b);
        }
    }

    private void Commit()
    {
        if (_editor.Chord.IsEmpty && _heldDots.Count > 0) return;
        _editor.Commit();
        Refresh();
    }

    // ------------------------------------------------------------------ keyboard

    private static readonly Dictionary<Key, int> DotKeys = new()
    {
        { Key.F, 1 }, { Key.D, 2 }, { Key.S, 3 }, { Key.J, 4 }, { Key.K, 5 }, { Key.L, 6 }, { Key.A, 7 }, { Key.OemSemicolon, 8 },
    };

    private void OnPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.KeyboardDevice.Modifiers.HasFlag(ModifierKeys.Control) || e.KeyboardDevice.Modifiers.HasFlag(ModifierKeys.Alt)) return;
        if (Tabs.SelectedIndex == 1)
        {
            if (LearnKeyboardEntry.IsKeyboardFocused) LearnKeyDown(e);
            return;
        }
        if (!KeyboardEntry.IsKeyboardFocused) return;
        if (DotKeys.TryGetValue(e.Key, out var dot))
        {
            if (_heldDots.TryAdd(KeyInterop.VirtualKeyFromKey(e.Key), dot)) _editor.PressDot(dot);
            e.Handled = true; Refresh(); return;
        }
        if (e.Key == Key.Space && !IsComboOpen()) { Commit(); e.Handled = true; return; }
        if (e.Key == Key.Back) { _editor.Backspace(); Refresh(); e.Handled = true; }
    }

    private void OnPreviewKeyUp(object sender, KeyEventArgs e)
    {
        if (Tabs.SelectedIndex == 1 || !KeyboardEntry.IsKeyboardFocused) return;
        if (DotKeys.ContainsKey(e.Key) && _heldDots.Remove(KeyInterop.VirtualKeyFromKey(e.Key)))
        {
            _editor.ReleaseDot(DotKeys[e.Key]);
            e.Handled = true;
            if (_heldDots.Count == 0) Commit(); else Refresh();
        }
    }

    private bool IsComboOpen() => Keyboard.FocusedElement is ComboBox combo && combo.IsDropDownOpen;

    // ------------------------------------------------------------------ buttons

    private void ModeBox_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!IsLoaded) return;
        RebuildEditor();
        ClearEditor();
    }

    private void RebuildEditor()
    {
        _router?.Dispose();
        _editor = new BrailleEditorModel(Mode);
        _editor.CharacterCommitted += print =>
        {
            if (print.Length == 1 && char.IsLetterOrDigit(print[0])) _services.Speaker.SpeakAnnouncement(print, interrupt: true);
        };
        _router = new BrailleDisplayRouter(_display, _editor);
    }

    private void ClearEditor()
    {
        _editor.Clear(); _heldDots.Clear(); _router?.Show(Array.Empty<int>(), 0); Refresh();
    }

    private void Commit_Click(object sender, RoutedEventArgs e) => Commit();
    private void Backspace_Click(object sender, RoutedEventArgs e) { _editor.Backspace(); Refresh(); }
    private void Clear_Click(object sender, RoutedEventArgs e) { ClearEditor(); _services.Speaker.SpeakAnnouncement("Cleared.", interrupt: true); }
    private void Speak_Click(object sender, RoutedEventArgs e) =>
        _services.Speaker.SpeakAnnouncement(_editor.Text.Length == 0 ? "Nothing typed yet." : _editor.Text, interrupt: true);
    private void DisplayBack_Click(object sender, RoutedEventArgs e) => _router?.LineBack();
    private void DisplayForward_Click(object sender, RoutedEventArgs e) => _router?.LineForward();

    private void ExportBrf_Click(object sender, RoutedEventArgs e) => ExportOne("brf", "BRF Braille file (*.brf)|*.brf");
    private void ExportPef_Click(object sender, RoutedEventArgs e) => ExportOne("pef", "PEF Braille file (*.pef)|*.pef");

    private void ExportOne(string format, string filter)
    {
        var dlg = new SaveFileDialog { FileName = "tobi-braille." + format, Filter = filter };
        if (dlg.ShowDialog(_window) != true) return;
        try
        {
            var translation = _editor.TypedTranslation();
            File.WriteAllText(dlg.FileName, format == "brf" ? BrailleFileFormats.ToBrf(translation) : BrailleFileFormats.ToPef("Tobi Braille", translation, "tobi-" + Guid.NewGuid()));
            _services.Speaker.SpeakAnnouncement("Braille file saved.", interrupt: true);
            _window.SetStatus("Braille file saved: " + dlg.FileName);
        }
        catch (Exception ex)
        {
            _services.Speaker.SpeakAnnouncement("The Braille file could not be saved: " + ex.Message, interrupt: true);
        }
    }

    /// <summary>Batch conversion: one BRF and one PEF file per document in the library.</summary>
    private void ExportAll_Click(object sender, RoutedEventArgs e)
    {
        var docs = _services.Library.ListDocuments();
        if (docs.Count == 0) { _services.Speaker.SpeakAnnouncement("There are no documents to convert.", interrupt: true); return; }
        var dlg = new OpenFolderDialog { Title = "Choose a folder for the Braille files" };
        if (dlg.ShowDialog(_window) != true) return;
        var ok = 0; var failed = 0; var unmapped = 0;
        foreach (var doc in docs)
        {
            try
            {
                var text = _services.Export.BuildPlainText(doc.Id);
                var translation = new BrailleTranslator().Translate(text, BrailleMode.UebGrade1);
                unmapped += translation.Unmapped.Count;
                if (!translation.IsComplete) { failed++; continue; }
                var safe = string.Join("_", doc.Title.Split(Path.GetInvalidFileNameChars())).Trim();
                if (safe.Length == 0) safe = "document";
                safe = (safe.Length > 100 ? safe[..100] : safe) + "-" + doc.Id;
                if (File.Exists(Path.Combine(dlg.FolderName, safe + ".brf")) || File.Exists(Path.Combine(dlg.FolderName, safe + ".pef"))) { failed++; continue; }
                File.WriteAllText(Path.Combine(dlg.FolderName, safe + ".brf"), BrailleFileFormats.ToBrf(translation));
                File.WriteAllText(Path.Combine(dlg.FolderName, safe + ".pef"), BrailleFileFormats.ToPef(doc.Title, translation, "tobi-doc-" + doc.Id));
                ok++;
            }
            catch { failed++; }
        }
        var message = $"{ok} of {docs.Count} documents converted to Braille." + (failed > 0 ? $" {failed} could not be converted." : "") + (unmapped > 0 ? $" {unmapped} unsupported characters prevented complete export." : "");
        _services.Speaker.SpeakAnnouncement(message, interrupt: true);
        _window.SetStatus(message);
    }

    // ------------------------------------------------------------------ converter
    private BrailleConversion? _conversion;
    private void ConverterChanged(object sender, RoutedEventArgs e)
    {
        if (ConvertResult == null || ConvertPef == null) return;
        _conversion = null;
        ConvertResult.Text = ""; ConvertStatus.Text = "";
        CopyConversion.IsEnabled = SpeakConversion.IsEnabled = ConvertBrf.IsEnabled = ConvertPef.IsEnabled = false;
    }

    private void Convert_Click(object sender, RoutedEventArgs e)
    {
        ConverterChanged(sender, e);
        try
        {
            var toPrint = ConvertDirection.SelectedIndex == 1;
            if (ConvertMode.SelectedItem is ComboBoxItem { Tag: string table })
            {
                if (_liblouis == null) throw new InvalidOperationException("Liblouis is unavailable.");
                _conversion = BrailleConverter.ConvertNative(ConvertInput.Text, _liblouis, table, toPrint);
            }
            else _conversion = BrailleConverter.Convert(ConvertInput.Text,
                ConvertMode.SelectedIndex == 1 ? BrailleMode.Computer8Dot : BrailleMode.UebGrade1, toPrint);
            ConvertResult.Text = _conversion.Output;
            ConvertStatus.Text = _conversion.Status;
            CopyConversion.IsEnabled = toPrint || _conversion.CanExportBraille;
            SpeakConversion.IsEnabled = toPrint;
            ConvertPef.IsEnabled = _conversion.CanExportBraille;
            ConvertBrf.IsEnabled = _conversion.CanExportBraille && _conversion.Translation!.Cells.All(cell => cell < 64);
        }
        catch (Exception ex) when (ex is ArgumentException or InvalidOperationException) { ConvertStatus.Text = ex.Message; }
        _services.Speaker.SpeakAnnouncement(ConvertStatus.Text, interrupt: true);
    }

    private void CopyConversion_Click(object sender, RoutedEventArgs e)
    {
        if (_conversion == null || !CopyConversion.IsEnabled) return;
        try { Clipboard.SetText(_conversion.Output); _window.SetStatus("Result copied.", speak: true); }
        catch { _window.SetStatus("The clipboard is unavailable. Try again.", speak: true); }
    }

    private void SpeakConversion_Click(object sender, RoutedEventArgs e)
    {
        if (_conversion != null && SpeakConversion.IsEnabled)
            _services.Speaker.SpeakAnnouncement(_conversion.Output, interrupt: true);
    }

    private void ConvertBrf_Click(object sender, RoutedEventArgs e) => SaveConversion(true);
    private void ConvertPef_Click(object sender, RoutedEventArgs e) => SaveConversion(false);
    private void SaveConversion(bool brf)
    {
        if (_conversion?.CanExportBraille != true) return;
        try
        {
            var content = brf ? BrailleFileFormats.ToBrf(_conversion.Translation!) :
                BrailleFileFormats.ToPef("Tobi Braille", _conversion.Translation!, "tobi-" + Guid.NewGuid());
            var ext = brf ? "brf" : "pef";
            var dlg = new SaveFileDialog { FileName = "tobi-conversion." + ext, Filter = $"Braille file (*.{ext})|*.{ext}" };
            if (dlg.ShowDialog(_window) == true)
            {
                File.WriteAllText(dlg.FileName, content);
                _window.SetStatus("Braille file saved.", speak: true);
            }
        }
        catch (Exception ex) { _window.SetStatus("Export failed: " + ex.Message, speak: true); }
    }

    // ------------------------------------------------------------------ learn

    private void LessonBox_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!IsLoaded || LessonBox.SelectedIndex < 0) return;
        var lesson = BrailleCourse.Lessons[LessonBox.SelectedIndex];
        LessonIntro.Text = lesson.Introduction;
        _tutor = null;
        Prompt.Text = ""; Feedback.Text = ""; Score.Text = ""; LearnBraille.Text = "";
    }

    private void Begin_Click(object sender, RoutedEventArgs e)
    {
        _tutor = new BrailleTutor(BrailleCourse.Lessons[LessonBox.SelectedIndex]);
        _learnChord = 0;
        ShowExercise(speak: true);
    }

    private void ShowExercise(bool speak)
    {
        var ex = _tutor!.Current;
        if (ex == null)
        {
            Prompt.Text = "Lesson complete.";
            Feedback.Text = $"{_tutor.Correct} correct out of {_tutor.Attempted} attempts.";
            Score.Text = "";
            if (speak) _services.Speaker.SpeakAnnouncement(Feedback.Text, interrupt: true);
            return;
        }
        Prompt.Text = ex.Prompt;
        if (speak) _services.Speaker.SpeakAnnouncement(ex.Prompt, interrupt: true);
    }

    private void LearnKeyDown(KeyEventArgs e)
    {
        if (_tutor?.Current == null) return;
        if (DotKeys.TryGetValue(e.Key, out var dot))
        {
            _learnChord |= 1 << (dot - 1);
            e.Handled = true; LearnBraille.Text = BrailleTranslator.ToUnicode(_learnChord).ToString(); return;
        }
        if (e.Key == Key.Space && !IsComboOpen()) { SubmitAnswer(); e.Handled = true; }
        else if (e.Key == Key.Back) { _learnChord = 0; LearnBraille.Text = ""; e.Handled = true; }
    }

    private void SubmitAnswer()
    {
        if (_tutor == null) return;
        var result = _tutor.Submit(_learnChord);
        _learnChord = 0;
        LearnBraille.Text = "";
        Feedback.Text = result.Message;
        Score.Text = $"{result.CorrectCount} correct of {result.Attempted} tried";
        _services.Speaker.SpeakAnnouncement(result.Message, interrupt: true);
        if (!result.LessonFinished) ShowExercise(speak: false);
        else ShowExercise(speak: false);
    }

    private void Answer_Click(object sender, RoutedEventArgs e) => SubmitAnswer();
    private void Skip_Click(object sender, RoutedEventArgs e) { _tutor?.Skip(); _learnChord = 0; LearnBraille.Text = ""; ShowExercise(speak: true); }

    private void Back_Click(object sender, RoutedEventArgs e) => _window.ShowHome();
}
