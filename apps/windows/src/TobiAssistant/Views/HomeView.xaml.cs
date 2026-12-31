using System.IO;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using TobiAssistant.Windows.Services;

using System;
using System.Linq;
using System.Threading.Tasks;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// Home: three large labelled actions. Import runs on a background thread
/// with spoken progress so a blind user always knows what is happening.
/// </summary>
public partial class HomeView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;

    public HomeView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        OpenDocumentButton.Focus();
    }

    private void OpenDocument_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = "Choose images or a PDF to read",
            Multiselect = true,
            Filter = "Readable documents (*.pdf;*.png;*.jpg;*.jpeg;*.webp;*.tif;*.tiff;*.bmp)|*.pdf;*.png;*.jpg;*.jpeg;*.webp;*.tif;*.tiff;*.bmp|All files (*.*)|*.*"
        };
        if (dialog.ShowDialog() != true) return;

        var files = dialog.FileNames;
        var window = _window;
        window.SetStatus("Processing…", speak: true);

        Task.Run(() =>
        {
            try
            {
                long lastId = -1;
                var images = files.Where(f => !f.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase)).ToArray();
                var pdfs = files.Where(f => f.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase)).ToArray();
                var progress = new WindowProgress(window);
                foreach (var pdf in pdfs)
                {
                    lastId = _services.Import.ImportPdf(pdf, progress);
                }
                if (images.Length > 0)
                {
                    lastId = _services.Import.ImportImages(images, progress);
                }
                if (lastId < 0) throw new ImportException("This file type is not supported.");
                var title = _services.Library.GetDocument(lastId)?.Title ?? "Document";
                Dispatcher.Invoke(() =>
                {
                    window.SetStatus($"Finished. {title} is ready to read.");
                    window.ShowReader(lastId);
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
    private void Settings_Click(object sender, RoutedEventArgs e) => _window.ShowSettings();

    private sealed class WindowProgress(MainWindow window) : ImportService.IProgress
    {
        public void Report(string message) => window.Dispatcher.Invoke(() => window.SetStatus(message));
    }
}
