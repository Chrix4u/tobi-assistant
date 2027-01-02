using System.IO;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using TobiAssistant.Windows.Services;

using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// Home (TA-001A §4 redesign): continue-reading card, action cards and the
/// most recent documents. Import runs on a background thread with spoken
/// progress so a blind user always knows what is happening.
/// </summary>
public partial class HomeView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;
    private long _continueDocumentId = -1;

    public HomeView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        LoadRecent();
        OpenDocumentButton.Focus();
    }

    private void LoadRecent()
    {
        var documents = _services.Library.ListDocuments();
        var continueDoc = documents.FirstOrDefault(d => d.ReadingPosition >= 0 && !d.Completed)
                          ?? documents.FirstOrDefault();
        if (continueDoc != null)
        {
            _continueDocumentId = continueDoc.Id;
            ContinueTitle.Text = continueDoc.Title;
            var opened = DateTimeOffset.FromUnixTimeMilliseconds(continueDoc.LastOpenedMs).LocalDateTime;
            ContinueDetail.Text = $"{continueDoc.PageCount} pages — {opened:MMMM d, yyyy} at {opened:h:mm tt}";
        }
        else
        {
            ContinueCard.Visibility = Visibility.Collapsed;
        }

        RecentList.Children.Clear();
        var recent = documents.Take(5).ToList();
        RecentHeader.Visibility = recent.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        foreach (var document in recent)
        {
            var button = new Button
            {
                Style = (Style)Application.Current.Resources["Tobi.NavButton"],
                Content = $"  {document.Title} — {document.PageCount} pages",
                Tag = document.Id
            };
            System.Windows.Automation.AutomationProperties.SetHelpText(button, "Open this document");
            button.Click += (_, _) => _window.ShowReader(document.Id);
            RecentList.Children.Add(button);
        }
    }

    private void Continue_Click(object sender, RoutedEventArgs e)
    {
        if (_continueDocumentId > 0) _window.ShowReader(_continueDocumentId);
    }

    private void OpenDocument_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = "Choose documents, images or a PDF to read",
            Multiselect = true,
            Filter = "Readable documents (*.pdf;*.docx;*.xlsx;*.pptx;*.html;*.htm;*.epub;*.txt;*.md;*.png;*.jpg;*.jpeg;*.webp;*.tif;*.tiff;*.bmp)|*.pdf;*.docx;*.xlsx;*.pptx;*.html;*.htm;*.epub;*.txt;*.md;*.png;*.jpg;*.jpeg;*.webp;*.tif;*.tiff;*.bmp|All files (*.*)|*.*"
        };
        if (dialog.ShowDialog() != true) return;

        var files = dialog.FileNames;
        var window = _window;
        window.SetStatus("Processing…", speak: true);

        Task.Run(() =>
        {
            try
            {
                ImportResult? last = null;
                var pdfs = files.Where(f => f.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase)).ToArray();
                var texts = files.Where(TobiAssistant.Core.Formats.RichTextExtractor.IsSupported).ToArray();
                var images = files.Where(f => !f.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase) && !TobiAssistant.Core.Formats.RichTextExtractor.IsSupported(f)).ToArray();
                var progress = new WindowProgress(window);
                foreach (var pdf in pdfs)
                {
                    last = _services.Import.ImportPdf(pdf, progress);
                }
                foreach (var text in texts)
                {
                    last = _services.Import.ImportTextFile(text, progress);
                }
                if (images.Length > 0)
                {
                    last = _services.Import.ImportImages(images, progress);
                }
                if (last is not { } result) throw new ImportException("This file type is not supported.");
                var title = _services.Library.GetDocument(result.DocumentId)?.Title ?? "Document";
                // TA-001A P0-5/P0-6: per-page issue summary, spoken and shown.
                var note = SummaryNote(result.Summary);
                Dispatcher.Invoke(() =>
                {
                    window.SetStatus(
                        $"Finished. {title} is ready to read." + (note.Length > 0 ? " " + note : ""));
                    window.ShowReader(result.DocumentId);
                });
            }
            catch (Exception ex)
            {
                Dispatcher.Invoke(() =>
                    window.SetStatus($"Could not import the document: {ex.Message}"));
            }
        });
    }

    private void MyDocuments_Click(object sender, RoutedEventArgs e) => _window.ShowDocuments();

    /// <summary>Localized per-page issue summary (P0-5/P0-6 + §1 repaired).</summary>
    internal static string SummaryNote(TobiAssistant.Core.ImportSummary summary)
    {
        var parts = new List<string>();
        if (summary.UnreadablePages > 0)
            parts.Add($"{summary.UnreadablePages} page(s) could not be fully read.");
        if (summary.EmptyPages > 0)
            parts.Add($"{summary.EmptyPages} page(s) had no readable text.");
        if (summary.LowConfidencePages > 0)
            parts.Add($"{summary.LowConfidencePages} page(s) may contain inaccurate text.");
        if (summary.HybridPages > 0)
            parts.Add($"{summary.HybridPages} page(s) also contained text in embedded images.");
        if (summary.RepairedPages > 0)
            parts.Add($"{summary.RepairedPages} page(s) had an unreadable text layer and were re-read with character recognition.");
        parts.AddRange(summary.Notes);
        return string.Join(" ", parts);
    }

    private sealed class WindowProgress(MainWindow window) : ImportService.IProgress
    {
        public void Report(string message) => window.Dispatcher.Invoke(() => window.SetStatus(message));
    }
}
