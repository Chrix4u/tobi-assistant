using System.Windows;
using System.Windows.Controls;
using TobiAssistant.Windows.Services;

using System;

namespace TobiAssistant.Windows.Views;

public partial class DocumentsView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;

    public DocumentsView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        Reload();
    }

    private void Reload()
    {
        var documents = _services.Library.ListDocuments();
        DocumentList.Items.Clear();
        foreach (var document in documents)
        {
            var label = $"{document.Title} — {document.PageCount} pages — last opened {FormatTime(document.LastOpenedMs)}";
            var item = new ListBoxItem { Content = label, Tag = document.Id };
            DocumentList.Items.Add(item);
        }
        if (DocumentList.Items.Count > 0) DocumentList.SelectedIndex = 0;
        _window.SetStatus(documents.Count > 0
            ? $"My Documents. {documents.Count} documents."
            : "No documents yet. Use Open Document to import your first document.");
    }

    private static string FormatTime(long unixMs) =>
        DateTimeOffset.FromUnixTimeMilliseconds(unixMs).LocalDateTime.ToString("d MMM yyyy, h:mm tt");

    private long? SelectedId() =>
        (DocumentList.SelectedItem as ListBoxItem)?.Tag is long id ? id : null;

    private void Open_Click(object sender, RoutedEventArgs e) => OpenSelected();

    private void DocumentList_OnMouseDoubleClick(object sender, System.Windows.Input.MouseButtonEventArgs e) =>
        OpenSelected();

    private void OpenSelected()
    {
        if (SelectedId() is { } id) _window.ShowReader(id);
    }

    private void Delete_Click(object sender, RoutedEventArgs e)
    {
        if (SelectedId() is not { } id) return;
        var document = _services.Library.GetDocument(id);
        // Deletion requires explicit confirmation (privacy directive §7).
        var confirmed = MessageBox.Show(
            $"Delete “{document?.Title}”? This permanently removes the document, its recognized text, bookmarks and reading position. This cannot be undone.",
            "Delete document?",
            MessageBoxButton.YesNo,
            MessageBoxImage.Warning,
            MessageBoxResult.No);
        if (confirmed != MessageBoxResult.Yes) return;
        _services.Library.DeleteDocument(id);
        _window.SetStatus("Document deleted.");
        Reload();
    }

    private void Share_Click(object sender, RoutedEventArgs e)
    {
        if (SelectedId() is not { } id) return;
        try
        {
            _window.SetStatus("Building searchable PDF…");
            var path = Task.Run(() => _services.Export.BuildSearchablePdf(id)).GetAwaiter().GetResult();
            ExportService.RevealInExplorer(path);
            _window.SetStatus("Export complete. The file is now shown in Explorer.");
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Export failed: {ex.Message}");
        }
    }

    private void Back_Click(object sender, RoutedEventArgs e) => _window.ShowHome();
}
