using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;
using Microsoft.Win32;
using TobiAssistant.Core;
using TobiAssistant.Windows.Services;

using System;
using System.Linq;
using System.Threading.Tasks;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// The reading experience on Windows (TA-001A §1/§3/§4): two synchronized
/// viewing modes (structured Reading view + faithful Original view with
/// highlight overlay), true pause/resume, sentence-level navigation,
/// sentence-accurate smooth auto-scroll that never steals focus, correct
/// highlight restoration (background AND weight), search, bookmarks, exports,
/// sharing and in-place Reprocess.
/// </summary>
public partial class ReaderView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;
    private readonly long _documentId;

    private TobiDocument _document = null!;
    private SentenceIndex _index = null!;
    private readonly List<(Run Run, int Global)> _runs = new();
    private List<string> _sentenceTexts = new();
    private int _currentSentence;

    /// <summary>§3: the run currently highlighted, with its ORIGINAL styling
    /// captured so unhighlighting restores BOTH background and weight.</summary>
    private Run? _highlighted;
    private Brush? _highlightedOriginalBackground;
    private FontWeight _highlightedOriginalWeight;

    /// <summary>§1 Original view state.</summary>
    private int _originalPage;
    private double _originalScale = 1.0;
    private System.Drawing.Bitmap? _originalBitmap;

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

        var settings = _services.Settings.Settings;
        var fontFamily = settings.ReaderFontFamily switch
        {
            "Serif" => new FontFamily("Georgia, 'Times New Roman', serif"),
            "Monospace" => new FontFamily("Consolas, 'Courier New', monospace"),
            _ => new FontFamily("Segoe UI, sans-serif")
        };
        var fontSize = 22 * settings.ReaderFontScale;
        var lineHeight = fontSize * 1.5 * settings.ReaderLineSpacing;

        var flowDocument = new FlowDocument
        {
            FontFamily = fontFamily,
            PagePadding = new Thickness(24)
        };
        _runs.Clear();
        _sentenceTexts = new List<string>(_index.Size);

        foreach (var page in _document.Pages)
        {
            // §1: page markers are clearly distinguished from content.
            var header = new Paragraph(new Run($"Page {page.PageIndex + 1} of {_document.PageCount}"))
            {
                FontSize = fontSize * 0.7,
                FontWeight = FontWeights.Bold,
                Foreground = (Brush)Application.Current.Resources["Tobi.TextSubtle"],
                Margin = new Thickness(0, 22, 0, 6)
            };
            flowDocument.Blocks.Add(header);

            foreach (var paragraphText in page.Paragraphs)
            {
                var isHeading = page.Blocks.FirstOrDefault(b =>
                    b.Kind == BlockKind.Heading && b.Text == paragraphText) != null;
                var isListItem = page.Blocks.FirstOrDefault(b =>
                    b.Kind == BlockKind.ListItem && b.Text == paragraphText) != null;

                var paragraph = new Paragraph
                {
                    FontSize = isHeading ? fontSize * 1.2 : fontSize,
                    FontWeight = isHeading ? FontWeights.Bold : FontWeights.Normal,
                    LineHeight = lineHeight,
                    Margin = new Thickness(isListItem ? 24 : 0, 10, 0, 10),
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
        OriginalPageTotal.Text = $" of {_document.PageCount}";
        TitleText.Text = _document.Title;
        // P1-01: the toolbar truncates long titles visually, but the tooltip
        // and the accessible name always carry the FULL document title.
        TitleText.ToolTip = _document.Title;
        System.Windows.Automation.AutomationProperties.SetName(TitleText, _document.Title);

        var saved = _services.Library.GetDocument(_documentId)?.ReadingPosition ?? -1;
        _currentSentence = saved >= 0 && saved < _sentenceTexts.Count ? saved : 0;
        _originalPage = Math.Clamp(_index.At(_currentSentence)?.PageIndex ?? 0, 0, Math.Max(0, _document.PageCount - 1));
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
                _services.Library.MarkCompleted(_documentId);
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

    /// <summary>§3: highlights the active sentence with a background ONLY (no
    /// weight change, no layout shift) and restores the previous run's
    /// ORIGINAL background AND weight — the 0.1.1 bug left old sentences
    /// bold because only the background was cleared.</summary>
    private void SetHighlight(int globalIndex, bool scrollTo, bool announce)
    {
        if (_highlighted != null)
        {
            _highlighted.Background = _highlightedOriginalBackground;
            _highlighted.FontWeight = _highlightedOriginalWeight;
        }
        _highlighted = null;

        var entry = _runs.FirstOrDefault(r => r.Global == globalIndex);
        if (entry.Run != null)
        {
            _highlightedOriginalBackground = entry.Run.Background;
            _highlightedOriginalWeight = entry.Run.FontWeight;
            entry.Run.Background = (Brush)Application.Current.Resources["Tobi.Highlight"];
            // The active sentence keeps its own weight — highlighting never
            // bolds text (§1: no font-weight change on the active sentence).
            _highlighted = entry.Run;
            if (scrollTo && FollowReading.IsChecked == true)
                SmoothScrollToRun(entry.Run);
            if (ModeOriginal.IsChecked == true) RefreshOriginalHighlight();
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

    /// <summary>§3: sentence-accurate SMOOTH scrolling that never steals
    /// keyboard or screen-reader focus (BringIntoView can move focus and
    /// jumps instead of scrolling).</summary>
    private void SmoothScrollToRun(Run run)
    {
        var scrollViewer = FindScrollViewer(DocViewer);
        if (scrollViewer == null) return;

        var rect = run.ContentStart.GetCharacterRect(LogicalDirection.Forward);
        var target = Math.Max(0, scrollViewer.VerticalOffset + rect.Top - (scrollViewer.ViewportHeight * 0.35));
        if (Math.Abs(target - scrollViewer.VerticalOffset) < 2.0) return;
        new ScrollAnimationBehavior(scrollViewer).AnimateTo(target, 280);
    }

    private static ScrollViewer? FindScrollViewer(DependencyObject root)
    {
        if (root is ScrollViewer viewer) return viewer;
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            var found = FindScrollViewer(child);
            if (found != null) return found;
        }
        return null;
    }

    /// <summary>Animates VerticalOffset (read-only) through a registered
    /// dependency property driving ScrollToVerticalOffset.</summary>
    private sealed class ScrollAnimationBehavior
    {
        private static readonly DependencyProperty OffsetProperty =
            DependencyProperty.RegisterAttached(
                "Offset", typeof(double), typeof(ScrollAnimationBehavior),
                new PropertyMetadata(0.0, OnOffsetChanged));

        private readonly ScrollViewer _viewer;

        public ScrollAnimationBehavior(ScrollViewer viewer) => _viewer = viewer;

        private static void OnOffsetChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
        {
            if (d is ScrollViewer viewer)
                viewer.ScrollToVerticalOffset((double)e.NewValue);
        }

        public void AnimateTo(double target, int milliseconds)
        {
            var animation = new DoubleAnimation
            {
                From = _viewer.VerticalOffset,
                To = target,
                Duration = TimeSpan.FromMilliseconds(milliseconds),
                EasingFunction = new QuadraticEase { EasingMode = EasingMode.EaseOut }
            };
            var storyboard = new Storyboard();
            Storyboard.SetTarget(animation, _viewer);
            Storyboard.SetTargetProperty(animation, new PropertyPath(OffsetProperty));
            storyboard.Children.Add(animation);
            storyboard.Begin();
        }
    }

    private void UpdatePositionText()
    {
        var sentence = _index.At(_currentSentence);
        PositionText.Text = sentence == null
            ? _document.Title
            : $"{_document.Title} — page {sentence.PageIndex + 1} of {_document.PageCount}";
    }

    private void FollowReading_Changed(object sender, RoutedEventArgs e)
    {
        // §3: turning Follow back on recentres on the current sentence.
        if (FollowReading.IsChecked == true)
            SetHighlight(_currentSentence, scrollTo: true, announce: false);
    }

    private void ReturnToPosition_Click(object sender, RoutedEventArgs e)
    {
        if (ModeOriginal.IsChecked == true)
        {
            var page = _index.At(_currentSentence)?.PageIndex ?? 0;
            ShowOriginalPage(page);
        }
        else
        {
            SetHighlight(_currentSentence, scrollTo: true, announce: false);
        }
        _window.SetStatus("Returned to the current reading position.", speak: false);
    }

    // ------------------------------------------------------------- view modes

    private void ModeReading_Checked(object sender, RoutedEventArgs e)
    {
        if (OriginalPanel == null || DocViewer == null) return;
        OriginalPanel.Visibility = Visibility.Collapsed;
        DocViewer.Visibility = Visibility.Visible;
        SetHighlight(_currentSentence, scrollTo: true, announce: false);
    }

    private void ModeOriginal_Checked(object sender, RoutedEventArgs e)
    {
        if (OriginalPanel == null || DocViewer == null) return;
        OriginalPanel.Visibility = Visibility.Visible;
        DocViewer.Visibility = Visibility.Collapsed;
        _originalPage = _index.At(_currentSentence)?.PageIndex ?? 0;
        ShowOriginalPage(_originalPage);
    }

    /// <summary>Renders the original page (PDFium for PDFs, stored image for
    /// scans/photos) and overlays the reading-region highlight when line
    /// coordinates exist (§1).</summary>
    private void ShowOriginalPage(int pageIndex)
    {
        _originalPage = Math.Clamp(pageIndex, 0, Math.Max(0, _document.PageCount - 1));
        OriginalPageNumber.Text = (_originalPage + 1).ToString();

        var page = _document.Pages.FirstOrDefault(p => p.PageIndex == _originalPage);
        _originalBitmap?.Dispose();
        _originalBitmap = null;

        try
        {
            var dir = StoragePaths.DocumentDir(_documentId);
            var originalPdf = System.IO.Path.Combine(dir, "original.pdf");
            if (page?.FromOcr == false && File.Exists(originalPdf))
            {
                _originalBitmap = DocnetPdfRenderer.RenderPage(originalPdf, _originalPage, maxSide: 2200);
            }
            if (_originalBitmap == null)
            {
                // P0-02: image/camera documents — show the UNTOUCHED
                // original-N file, never the contrast-enhanced page-N.jpg
                // approximation; fall back to the processed image only when
                // no original was preserved.
                var originalImage = System.IO.Path.Combine(dir, $"original-{_originalPage}");
                if (File.Exists(originalImage))
                    _originalBitmap = new System.Drawing.Bitmap(originalImage);
            }
            if (_originalBitmap == null && page?.ImagePath is { } relative)
            {
                var full = System.IO.Path.Combine(dir, relative);
                if (File.Exists(full))
                    _originalBitmap = new System.Drawing.Bitmap(full);
            }
        }
        catch
        {
            // rendering failure is announced, never fatal
        }

        if (_originalBitmap == null)
        {
            OriginalImage.Source = null;
            _window.SetStatus("The original page could not be rendered for this page.", speak: false);
            HighlightCanvas.Children.Clear();
            return;
        }

        var source = System.Windows.Interop.Imaging.CreateBitmapSourceFromHBitmap(
            _originalBitmap.GetHbitmap(), IntPtr.Zero, Int32Rect.Empty,
            System.Windows.Media.Imaging.BitmapSizeOptions.FromEmptyOptions());
        OriginalImage.Source = source;
        OriginalImage.Width = _originalBitmap.Width;
        OriginalImage.Height = _originalBitmap.Height;
        OriginalCanvasHost.Width = _originalBitmap.Width;
        OriginalCanvasHost.Height = _originalBitmap.Height;
        ApplyOriginalScale();
        RefreshOriginalHighlight();
    }

    /// <summary>Draws translucent accent rectangles over the layout lines that
    /// carry the active sentence — only when coordinates are reliable.</summary>
    private void RefreshOriginalHighlight()
    {
        HighlightCanvas.Children.Clear();
        var page = _document.Pages.FirstOrDefault(p => p.PageIndex == _originalPage);
        if (page == null || page.Lines.Count == 0 || _originalBitmap == null) return;

        var sentence = _index.At(_currentSentence);
        if (sentence == null || sentence.PageIndex != _originalPage) return;
        var target = sentence.Text.Trim();

        double pageWidthPoints;
        double pageHeightPoints;
        if (page.Lines.Count > 0 && page.Lines.Max(l => l.X + l.Width) > 0)
        {
            pageWidthPoints = Math.Max(page.Lines.Max(l => l.X + l.Width), 1);
            pageHeightPoints = Math.Max(page.Lines.Max(l => l.Top + l.Height), 1);
        }
        else
        {
            pageWidthPoints = 595;
            pageHeightPoints = 842;
        }
        var scaleX = _originalBitmap.Width / pageWidthPoints;
        var scaleY = _originalBitmap.Height / pageHeightPoints;

        foreach (var line in page.Lines)
        {
            var normalized = line.Text.Trim();
            if (normalized.Length == 0) continue;
            var overlaps = normalized.Contains(target, StringComparison.Ordinal) ||
                           target.Contains(normalized, StringComparison.Ordinal);
            if (!overlaps) continue;

            var rect = new Rectangle
            {
                Width = Math.Max(line.Width * scaleX, 4),
                Height = Math.Max(line.Height * scaleY, 4),
                RadiusX = 3,
                RadiusY = 3,
                Fill = new SolidColorBrush(Color.FromArgb(110, 255, 209, 102)),
                Stroke = new SolidColorBrush(Color.FromArgb(200, 230, 160, 30)),
                StrokeThickness = 1
            };
            Canvas.SetLeft(rect, line.X * scaleX);
            Canvas.SetTop(rect, Math.Max(0, line.Top - line.Height * 0.15) * scaleY);
            HighlightCanvas.Children.Add(rect);
        }
    }

    private void ApplyOriginalScale()
    {
        OriginalCanvasHost.LayoutTransform = new ScaleTransform(_originalScale, _originalScale);
    }

    private void OriginalPrevPage_Click(object sender, RoutedEventArgs e) => ShowOriginalPage(_originalPage - 1);
    private void OriginalNextPage_Click(object sender, RoutedEventArgs e) => ShowOriginalPage(_originalPage + 1);

    private void ZoomIn_Click(object sender, RoutedEventArgs e)
    {
        _originalScale = Math.Min(5.0, _originalScale * 1.25);
        ApplyOriginalScale();
    }

    private void ZoomOut_Click(object sender, RoutedEventArgs e)
    {
        _originalScale = Math.Max(0.25, _originalScale / 1.25);
        ApplyOriginalScale();
    }

    private void ZoomFit_Click(object sender, RoutedEventArgs e)
    {
        if (OriginalScroll.ViewportWidth > 0 && OriginalImage.Width > 0)
            _originalScale = Math.Max(0.25, Math.Min(5.0,
                OriginalScroll.ViewportWidth / (OriginalImage.Width + 24)));
        ApplyOriginalScale();
    }

    private void OriginalScroll_PreviewMouseWheel(object sender, MouseWheelEventArgs e)
    {
        // Ctrl+wheel zooms the original page (§1 zooming).
        if (Keyboard.Modifiers != ModifierKeys.Control) return;
        if (e.Delta > 0) ZoomIn_Click(this, e);
        else ZoomOut_Click(this, e);
        e.Handled = true;
    }

    // ------------------------------------------------------------- search

    private void SearchToggle_Click(object sender, RoutedEventArgs e)
    {
        var visible = SearchPanel.Visibility != Visibility.Visible;
        SearchPanel.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;
        ResultsList.Visibility = Visibility.Collapsed;
        if (visible) SearchBox.Focus();
    }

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
        // Jump happens on Enter (OnKeyDown) to avoid jumping on arrow browse.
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
            SearchPanel.Visibility = Visibility.Visible;
            SearchBox.Focus();
            e.Handled = true;
        }
    }

    private void CloseLists_Click(object sender, RoutedEventArgs e)
    {
        ResultsList.Visibility = Visibility.Collapsed;
    }

    // ------------------------------------------------------------- bookmarks

    private void AddBookmark_Click(object sender, RoutedEventArgs e)
    {
        var sentence = _index.At(_currentSentence);
        if (sentence == null) return;
        _services.Library.AddBookmark(_documentId, sentence, anchorText: sentence.Text);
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

    // ------------------------------------------------------------- export/share

    private void More_Click(object sender, RoutedEventArgs e)
    {
        var menu = new ContextMenu
        {
            FontSize = 18
        };
        // P1-01: secondary actions live here (accessible overflow menu) so
        // the toolbar keeps the view-mode switch visible at all times.
        var addBookmark = new MenuItem { Header = "Add _bookmark at reading position" };
        addBookmark.Click += AddBookmark_Click;
        var bookmarkList = new MenuItem { Header = "Show _bookmark list" };
        bookmarkList.Click += ToggleBookmarks_Click;
        var reprocess = new MenuItem { Header = "_Reprocess document…" };
        reprocess.Click += (s, args) => Reprocess_Click(s, args, forceOcr: false);
        var reprocessOcr = new MenuItem
        {
            Header = "Reprocess with _forced OCR…"
        };
        System.Windows.Automation.AutomationProperties.SetHelpText(reprocessOcr,
            "Ignore the embedded PDF text and read every page with character recognition. " +
            "Use this when the embedded text sounds wrong.");
        reprocessOcr.Click += (s, args) => Reprocess_Click(s, args, forceOcr: true);
        var exportText = new MenuItem { Header = "Export _text…" };
        exportText.Click += ExportText_Click;
        var exportPdf = new MenuItem { Header = "Export searchable _PDF…" };
        exportPdf.Click += ExportPdf_Click;
        var share = new MenuItem { Header = "_Share (reveal in Explorer)" };
        share.Click += Share_Click;
        menu.Items.Add(addBookmark);
        menu.Items.Add(bookmarkList);
        menu.Items.Add(new Separator());
        menu.Items.Add(reprocess);
        menu.Items.Add(reprocessOcr);
        menu.Items.Add(new Separator());
        menu.Items.Add(exportText);
        menu.Items.Add(exportPdf);
        menu.Items.Add(new Separator());
        menu.Items.Add(share);
        menu.PlacementTarget = (Button)sender;
        menu.Placement = System.Windows.Controls.Primitives.PlacementMode.Bottom;
        menu.IsOpen = true;
    }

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
        foreach (var c in System.IO.Path.GetInvalidFileNameChars()) name = name.Replace(c, ' ');
        return string.IsNullOrWhiteSpace(name) ? "document" : name.Trim();
    }

    // ------------------------------------------------------------- reprocess

    /// <summary>§1: Reprocess Document — re-runs extraction in place; the
    /// document, bookmarks (relocated) and reading history are preserved.
    /// P0-03: [forceOcr] re-reads every page with OCR when the user does not
    /// trust the embedded PDF text layer.</summary>
    private async void Reprocess_Click(object sender, RoutedEventArgs e, bool forceOcr = false)
    {
        var button = sender as System.Windows.Controls.Primitives.ButtonBase;
        if (button != null) button.IsEnabled = false;
        _window.SetStatus(forceOcr
            ? "Re-reading every page with character recognition (embedded text ignored)…"
            : "Reprocessing document with the current reading engine…");
        try
        {
            var result = await Task.Run(() => _services.Import.ReprocessPdf(_documentId,
                new StatusProgress(message => Dispatcher.Invoke(() =>
                    _window.SetStatus(message, speak: false))), forceOcr));
            LoadDocument();
            var downgraded = result.DowngradedBookmarks > 0
                ? $" {result.DowngradedBookmarks} bookmark(s) could only be moved to their page."
                : "";
            _window.SetStatus($"Document reprocessed.{downgraded}");
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Reprocessing failed: {ex.Message}");
        }
        finally
        {
            if (button != null) button.IsEnabled = true;
        }
    }

    /// <summary>P0-03: the user-selectable forced-OCR reprocess entry.</summary>
    private void ReprocessForceOcr_Click(object sender, RoutedEventArgs e) =>
        Reprocess_Click(sender, e, forceOcr: true);

    /// <summary>Marshals importer progress messages to the status live region.</summary>
    private sealed class StatusProgress(Action<string> report) : ImportService.IProgress
    {
        public void Report(string message) => report(message);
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

    /// <summary>
    /// TA-006: runs a voice command in the reader. Returns false when the command does not
    /// belong here. Sensitive commands never arrive unconfirmed (the shared engine gates them).
    /// </summary>
    public bool ExecuteVoice(TobiAssistant.Core.Voice.VoiceCommandId id, string? argument)
    {
        var args = new RoutedEventArgs();
        switch (id)
        {
            case TobiAssistant.Core.Voice.VoiceCommandId.ReadAloud:
            case TobiAssistant.Core.Voice.VoiceCommandId.Resume:
                if (!_services.Speaker.IsReading || _services.Speaker.IsPaused()) PlayPause_Click(this, args);
                return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.Pause:
                if (_services.Speaker.IsReading && !_services.Speaker.IsPaused()) PlayPause_Click(this, args);
                return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.StopReading: Stop_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.NextSentence: NextSentence_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.PreviousSentence: PreviousSentence_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.NextParagraph: NextParagraph_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.PreviousParagraph: PreviousParagraph_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.NextPage: NextPage_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.PreviousPage: PreviousPage_Click(this, args); return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.GoToPage:
            case TobiAssistant.Core.Voice.VoiceCommandId.ReadPage:
                if (int.TryParse(argument, out var page) && page >= 1 && page <= _document.PageCount)
                {
                    Skip(_index.FirstOfPage(page - 1));
                    if (id == TobiAssistant.Core.Voice.VoiceCommandId.ReadPage && !_services.Speaker.IsReading) PlayPause_Click(this, args);
                    _window.SetStatus($"Page {page} of {_document.PageCount}.");
                }
                else _window.SetStatus($"There is no page {argument}. This document has {_document.PageCount} pages.");
                return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.Search:
                SearchPanel.Visibility = Visibility.Visible;
                SearchBox.Text = argument ?? "";
                SearchBox_OnKeyDown(SearchBox, new System.Windows.Input.KeyEventArgs(Keyboard.PrimaryDevice, PresentationSource.FromVisual(this)!, 0, System.Windows.Input.Key.Enter) { RoutedEvent = System.Windows.Input.Keyboard.KeyDownEvent });
                return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.Repeat:
                Skip(_currentSentence);
                if (!_services.Speaker.IsReading) PlayPause_Click(this, args);
                return true;
            case TobiAssistant.Core.Voice.VoiceCommandId.Help:
                return false;
            default:
                return false;
        }
    }

    private void Back_Click(object sender, RoutedEventArgs e)
    {
        _services.Speaker.StopReading();
        _services.Library.SaveReadingPosition(_documentId, _currentSentence);
        _window.CloseReader();
    }

    private void ReaderView_OnUnloaded(object sender, RoutedEventArgs e)
    {
        _services.Speaker.StopReading();
        _originalBitmap?.Dispose();
        _originalBitmap = null;
        try { _services.Library.SaveReadingPosition(_documentId, _currentSentence); } catch { }
    }
}
