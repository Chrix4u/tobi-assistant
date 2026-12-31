using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using Microsoft.Win32;
using TobiAssistant.Core;
using TobiAssistant.Windows.Services;

using System;
using System.Linq;
using System.Threading.Tasks;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// The reading experience on Windows: FlowDocument text with the spoken
/// sentence highlighted, true pause/resume, sentence/paragraph/page
/// navigation, search, bookmarks, exports and sharing.
/// </summary>
public partial class ReaderView : UserControl
{
    private static readonly Brush Highlight = Brushes.Gold;

    private readonly MainWindow _window;
    private readonly AppServices _services;
    private readonly long _documentId;

    private TobiDocument _document = null!;
    private SentenceIndex _index = null!;
    private readonly List<(Run Run, int Global)> _runs = new();
    private List<string> _sentenceTexts = new();
    private int _currentSentence;
    private Run? _highlighted;

    public ReaderView(MainWindow window, AppServices services, long documentId)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        _documentId = documentId;

        LoadDocument();
        SpeedSlider.Value = _services.Settings.Settings.SpeechRate;
        UpdateSpeedLabel();
    }

    private void LoadDocument()
    {
        try
        {
            _document = _services.Library.LoadDocument(_documentId);
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Could not open the document: {ex.Message}");
            _window.ShowHome();
            return;
        }

        _index = TextSegmenter.BuildSentenceIndex(_document);

        var flowDocument = new FlowDocument();
        _runs.Clear();
        _sentenceTexts = new List<string>(_index.Size);

        foreach (var page in _document.Pages)
        {
            var header = new Paragraph(new Run($"Page {page.PageIndex + 1}"))
            {
                FontSize = 15,
                FontWeight = FontWeights.Bold,
                Foreground = Brushes.Gray,
                Margin = new Thickness(0, 18, 0, 4)
            };
            flowDocument.Blocks.Add(header);

            foreach (var paragraphText in page.Paragraphs)
            {
                var paragraph = new Paragraph
                {
                    FontSize = 22 * _services.Settings.Settings.FontScale,
                    LineHeight = 34 * _services.Settings.Settings.FontScale,
                    Margin = new Thickness(0, 10, 0, 10),
                    TextAlignment = TextAlignment.Left
                };
                var first = true;
                foreach (var sentence in TextSegmenter.SplitSentences(paragraphText))
                {
                    if (!first) paragraph.Inlines.Add(new Run(" "));
                    first = false;
                    var run = new Run(sentence);
                    paragraph.Inlines.Add(run);
                    _runs.Add((run, _sentenceTexts.Count));
                    _sentenceTexts.Add(sentence);
                }
                if (paragraph.Inlines.Count > 0) flowDocument.Blocks.Add(paragraph);
            }
        }

        DocViewer.Document = flowDocument;

        var saved = _services.Library.GetDocument(_documentId)?.ReadingPosition ?? -1;
        _currentSentence = saved >= 0 && saved < _sentenceTexts.Count ? saved : 0;
        AnnounceLowConfidenceIfNeeded();
        SetHighlight(_currentSentence, scrollTo: true, announce: false);
        UpdatePositionText();

        _window.SetStatus($"{_document.Title}. {_document.PageCount} pages. Press Read aloud to start.");
        PlayButton.Focus();
    }

    // ------------------------------------------------------------- transport

    private void PlayPause_Click(object sender, RoutedEventArgs e)
    {
        if (_services.Speaker.IsReading && !_services.Speaker.IsPaused())
        {
            _services.Speaker.Pause();
            PlayButton.Content = "_Resume";
            _window.SetStatus("Paused.", speak: false);
            return;
        }
        if (_services.Speaker.IsReading && _services.Speaker.IsPaused())
        {
            _services.Speaker.Resume();
            PlayButton.Content = "_Pause";
            return;
        }

        _services.Speaker.ApplySettings(_services.Settings.Settings);
        PlayButton.Content = "_Pause";
        _services.Speaker.StartReading(new SpeakerService.ReadingRequest
        {
            Sentences = _sentenceTexts,
            StartIndex = _currentSentence,
            OnSentenceStarted = i => Dispatcher.Invoke(() =>
            {
                _currentSentence = i;
                SetHighlight(i, scrollTo: true, announce: false);
                UpdatePositionText();
                _services.Library.SaveReadingPosition(_documentId, i);
            }),
            OnFinished = () => Dispatcher.Invoke(() =>
            {
                PlayButton.Content = "_Read aloud";
                _window.SetStatus("End of document.", speak: false);
            })
        });
    }

    private void Stop_Click(object sender, RoutedEventArgs e)
    {
        _services.Speaker.StopReading();
        PlayButton.Content = "_Read aloud";
        _services.Library.SaveReadingPosition(_documentId, _currentSentence);
        _window.SetStatus("Stopped. Your position is saved.", speak: false);
    }

    private void Skip(int target)
    {
        var bounded = Math.Clamp(target, 0, Math.Max(0, _sentenceTexts.Count - 1));
        var wasReading = _services.Speaker.IsReading;
        _services.Speaker.StopReading();
        _currentSentence = bounded;
        SetHighlight(bounded, scrollTo: true, announce: true);
        UpdatePositionText();
        AnnounceLowConfidenceIfNeeded();
        _services.Library.SaveReadingPosition(_documentId, bounded);
        if (wasReading) PlayPause_Click(this, new RoutedEventArgs()); // restart at new spot
    }

    private void NextSentence_Click(object sender, RoutedEventArgs e) => Skip(_currentSentence + 1);
    private void PreviousSentence_Click(object sender, RoutedEventArgs e) => Skip(_currentSentence - 1);
    private void NextParagraph_Click(object sender, RoutedEventArgs e) =>
        Skip(_index.FirstOfNextParagraph(_currentSentence));
    private void PreviousParagraph_Click(object sender, RoutedEventArgs e) =>
        Skip(_index.FirstOfParagraph(_currentSentence));
    private void NextPage_Click(object sender, RoutedEventArgs e)
    {
        var current = _index.At(_currentSentence);
        if (current != null && current.PageIndex + 1 < _document.PageCount)
            Skip(_index.FirstOfPage(current.PageIndex + 1));
    }
    private void PreviousPage_Click(object sender, RoutedEventArgs e)
    {
        var current = _index.At(_currentSentence);
        if (current is { PageIndex: > 0 }) Skip(_index.FirstOfPage(current.PageIndex - 1));
    }

    /// <summary>TA-001A P0-6: warn once per low-confidence page.</summary>
    private readonly HashSet<int> _announcedLowConfidencePages = new();

    private void AnnounceLowConfidenceIfNeeded()
    {
        var sentence = _index.At(_currentSentence);
        if (sentence == null) return;
        var page = _document.Pages.FirstOrDefault(p => p.PageIndex == sentence.PageIndex);
        if (page is { LowConfidence: true } && _announcedLowConfidencePages.Add(sentence.PageIndex))
        {
            _window.SetStatus(
                $"Heads up: some text on page {sentence.PageIndex + 1} may be inaccurate.",
                speak: false);
        }
    }

    // ------------------------------------------------------------- highlight

    private void SetHighlight(int globalIndex, bool scrollTo, bool announce)
    {
        if (_highlighted != null) _highlighted.Background = null;
        _highlighted = null;
        var entry = _runs.FirstOrDefault(r => r.Global == globalIndex);
        if (entry.Run != null)
        {
            entry.Run.Background = Highlight;
            entry.Run.FontWeight = FontWeights.Bold;
            _highlighted = entry.Run;
            if (scrollTo) entry.Run.BringIntoView();
        }
        if (announce)
        {
            var sentence = _index.At(globalIndex);
            if (sentence != null)
            {
                _window.SetStatus(
                    $"Page {sentence.PageIndex + 1}, paragraph {sentence.ParagraphIndex + 1}, sentence {sentence.SentenceIndex + 1}.",
                    speak: false);
            }
        }
    }

    private void UpdatePositionText()
    {
        var sentence = _index.At(_currentSentence);
        PositionText.Text = sentence == null
            ? _document.Title
            : $"{_document.Title} — page {sentence.PageIndex + 1} of {_document.PageCount}";
    }

    // ------------------------------------------------------------- search

    private void SearchBox_OnKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key != Key.Enter) return;
        var query = SearchBox.Text;
        if (string.IsNullOrWhiteSpace(query))
        {
            ResultsList.Visibility = Visibility.Collapsed;
            return;
        }
        var hits = SearchEngine.Search(_document, _index, query);
        ResultsList.Items.Clear();
        foreach (var hit in hits.Take(50))
        {
            var label = $"Page {hit.PageIndex + 1}: {hit.ParagraphText.Trim()}";
            var item = new ListBoxItem { Content = label, Tag = hit.GlobalSentenceIndex };
            ResultsList.Items.Add(item);
        }
        ResultsList.Visibility = ResultsList.Items.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        _window.SetStatus(hits.Count == 0
            ? $"No results for “{query}”."
            : $"{hits.Count} results for “{query}”. Use the arrow keys and Enter to jump.");
    }

    private void ResultsList_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if ((ResultsList.SelectedItem as ListBoxItem)?.Tag is int global && Keyboard.IsKeyDown(Key.Enter) == false)
        {
            // Jump happens on Enter (see below) to avoid jumping on arrow browse.
        }
    }

    protected override void OnKeyDown(KeyEventArgs e)
    {
        base.OnKeyDown(e);
        if (e.Key == Key.Enter && ResultsList.Visibility == Visibility.Visible &&
            ResultsList.SelectedItem is ListBoxItem { Tag: int global })
        {
            Skip(global);
            e.Handled = true;
        }
        else if (e.Key == Key.F && Keyboard.Modifiers == ModifierKeys.Control)
        {
            SearchBox.Focus();
            e.Handled = true;
        }
    }

    private void CloseLists_Click(object sender, RoutedEventArgs e)
    {
        ResultsList.Visibility = Visibility.Collapsed;
        BookmarksPanelVisibility(false);
    }

    // ------------------------------------------------------------- bookmarks

    private void AddBookmark_Click(object sender, RoutedEventArgs e)
    {
        var sentence = _index.At(_currentSentence);
        if (sentence == null) return;
        _services.Library.AddBookmark(_documentId, sentence);
        _window.SetStatus("Bookmark added.");
    }

    private void ToggleBookmarks_Click(object sender, RoutedEventArgs e)
    {
        var bookmarks = _services.Library.ListBookmarks(_documentId);
        ResultsList.Items.Clear();
        foreach (var bookmark in bookmarks)
        {
            var label = $"Page {bookmark.PageIndex + 1}: {bookmark.Label}";
            var item = new ListBoxItem { Content = label, Tag = bookmark.GlobalSentenceIndex };
            ResultsList.Items.Add(item);
        }
        ResultsList.Visibility = ResultsList.Items.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        _window.SetStatus(bookmarks.Count == 0
            ? "No bookmarks yet."
            : $"{bookmarks.Count} bookmarks. Use arrow keys and Enter to jump to one.");
    }

    private void BookmarksPanelVisibility(bool visible) =>
        ResultsList.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;

    // ------------------------------------------------------------- export

    private void ExportText_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new SaveFileDialog
        {
            Title = "Export as text",
            Filter = "Text file (*.txt)|*.txt",
            FileName = SafeName() + ".txt"
        };
        if (dialog.ShowDialog() != true) return;
        try
        {
            _services.Export.ExportText(_documentId, dialog.FileName);
            _window.SetStatus("Text export complete.");
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Export failed: {ex.Message}");
        }
    }

    private void ExportPdf_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new SaveFileDialog
        {
            Title = "Export searchable PDF",
            Filter = "PDF document (*.pdf)|*.pdf",
            FileName = SafeName() + ".pdf"
        };
        if (dialog.ShowDialog() != true) return;
        _window.SetStatus("Building searchable PDF…");
        try
        {
            var result = Task.Run(() => _services.Export.BuildSearchablePdf(_documentId)).GetAwaiter().GetResult();
            File.Copy(result.FilePath, dialog.FileName, overwrite: true);
            _window.SetStatus(result.UnrepresentableCharacters > 0
                ? $"Searchable PDF exported, but {result.UnrepresentableCharacters} character(s) could not be embedded and were transcribed."
                : "Searchable PDF export complete. The text is selectable and searchable.");
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Export failed: {ex.Message}");
        }
    }

    private void Share_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            _window.SetStatus("Building searchable PDF…");
            var result = Task.Run(() => _services.Export.BuildSearchablePdf(_documentId)).GetAwaiter().GetResult();
            ExportService.RevealInExplorer(result.FilePath);
            _window.SetStatus(result.UnrepresentableCharacters > 0
                ? $"Export complete, but {result.UnrepresentableCharacters} character(s) could not be embedded and were transcribed. The file is now shown in Explorer."
                : "Export complete. The file is now shown in Explorer.");
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Export failed: {ex.Message}");
        }
    }

    private string SafeName()
    {
        var name = _document.Title;
        foreach (var c in Path.GetInvalidFileNameChars()) name = name.Replace(c, ' ');
        return string.IsNullOrWhiteSpace(name) ? "document" : name.Trim();
    }

    // ------------------------------------------------------------- misc

    private void SpeedSlider_OnValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_services == null) return;
        _services.Settings.Save(s => s.SpeechRate = SpeedSlider.Value);
        _services.Speaker.ApplySettings(_services.Settings.Settings);
        UpdateSpeedLabel();
    }

    private void UpdateSpeedLabel() =>
        SpeedLabel.Text = $"{SpeedSlider.Value:0.0}x";

    private void Back_Click(object sender, RoutedEventArgs e)
    {
        _services.Speaker.StopReading();
        _services.Library.SaveReadingPosition(_documentId, _currentSentence);
        _window.ShowDocuments();
    }

    private void ReaderView_OnUnloaded(object sender, RoutedEventArgs e)
    {
        _services.Speaker.StopReading();
        try { _services.Library.SaveReadingPosition(_documentId, _currentSentence); } catch { }
    }
}
