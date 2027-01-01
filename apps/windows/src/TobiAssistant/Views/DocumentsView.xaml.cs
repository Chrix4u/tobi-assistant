using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using TobiAssistant.Windows.Services;

using System;
using System.Linq;
using System.Threading.Tasks;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// My Documents (TA-001A §5): debounced search over titles, file names and
/// the FULL TEXT of every page (FTS when the bundled SQLite provides it),
/// filters by type/status/bookmarked plus import/opened/READING-date ranges,
/// sorting, live result counts and accessible empty/loading states. The list
/// is virtualized and all queries run on background threads with indexes.
/// </summary>
public partial class DocumentsView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;
    private readonly DispatcherTimer _searchDebounce;

    public DocumentsView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        // §5: 300 ms debounce — typing stays responsive on huge libraries.
        _searchDebounce = new DispatcherTimer(DispatcherPriority.Background)
        {
            Interval = TimeSpan.FromMilliseconds(300)
        };
        _searchDebounce.Tick += (_, _) =>
        {
            _searchDebounce.Stop();
            _ = ReloadAsync();
        };
        Reload();
    }

    private DocumentQuery BuildQuery()
    {
        long? ToEndOfDay(DatePicker picker) =>
            picker.SelectedDate is { } date
                ? new DateTimeOffset(date.Year, date.Month, date.Day, 23, 59, 59, TimeSpan.Zero).ToUnixTimeMilliseconds()
                : null;
        long? ToStartOfDay(DatePicker picker) =>
            picker.SelectedDate is { } date
                ? new DateTimeOffset(date.Year, date.Month, date.Day, 0, 0, 0, TimeSpan.Zero).ToUnixTimeMilliseconds()
                : null;

        var type = (TypeFilter.SelectedItem as ComboBoxItem)?.Tag as string;
        var status = (StatusFilter.SelectedItem as ComboBoxItem)?.Tag as string;
        var sort = (SortBy.SelectedItem as ComboBoxItem)?.Tag as string ?? DocumentQuery.SortRecentlyRead;

        return new DocumentQuery(
            SearchText: string.IsNullOrWhiteSpace(SearchBox.Text) ? null : SearchBox.Text.Trim(),
            SourceType: type is "all" or null ? null : type,
            ImportStartMs: ToStartOfDay(ImportFrom),
            ImportEndMs: ToEndOfDay(ImportTo),
            OpenedStartMs: ToStartOfDay(OpenedFrom),
            OpenedEndMs: ToEndOfDay(OpenedTo),
            ReadStartMs: ToStartOfDay(ReadFrom),
            ReadEndMs: ToEndOfDay(ReadTo),
            BookmarkedOnly: BookmarkedOnly.IsChecked == true,
            Status: string.IsNullOrEmpty(status) ? null : status,
            Sort: sort);
    }

    private void Reload() => _ = ReloadAsync();

    private async Task ReloadAsync()
    {
        // §5: accessible loading state while the query runs.
        LoadingState.Visibility = Visibility.Visible;
        LoadingState.Text = _services.Library.IsFtsAvailable && !string.IsNullOrWhiteSpace(SearchBox.Text)
            ? "Searching document text…"
            : "Loading documents…";
        DocumentList.Items.Clear();

        var query = BuildQuery();
        var documents = await Task.Run(() => _services.Library.QueryDocuments(query));

        DocumentList.Items.Clear();
        foreach (var document in documents)
        {
            var status = document.Completed ? "completed"
                : document.ReadingPosition >= 0 ? "in progress"
                : "unread";
            var label =
                $"{document.Title} — {document.PageCount} pages — {status} — last opened {FormatTime(document.LastOpenedMs)}";
            var item = new ListBoxItem { Content = label, Tag = document.Id };
            DocumentList.Items.Add(item);
        }

        ResultCount.Text = documents.Count == 1
            ? "1 document"
            : $"{documents.Count} documents";

        var hasFilters = query.SearchText != null || query.SourceType != null || query.Status != null ||
                         query.BookmarkedOnly || query.ImportStartMs != null || query.ImportEndMs != null ||
                         query.OpenedStartMs != null || query.OpenedEndMs != null ||
                         query.ReadStartMs != null || query.ReadEndMs != null;
        EmptyState.Visibility = documents.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        EmptyStateDetail.Text = hasFilters
            ? "Nothing matches the current search and filters. Choose Clear filters to see everything."
            : "No documents yet. Use Open Document to import your first document.";
        LoadingState.Visibility = Visibility.Collapsed;

        if (DocumentList.Items.Count > 0) DocumentList.SelectedIndex = 0;
        _window.SetStatus(documents.Count > 0
            ? $"My Documents. {documents.Count} document(s)."
            : EmptyStateDetail.Text, speak: false);
    }

    private static string FormatTime(long unixMs) =>
        DateTimeOffset.FromUnixTimeMilliseconds(unixMs).LocalDateTime.ToString("d MMM yyyy, h:mm tt");

    private long? SelectedId() =>
        (DocumentList.SelectedItem as ListBoxItem)?.Tag is long id ? id : null;

    private void SearchBox_OnTextChanged(object sender, TextChangedEventArgs e)
    {
        // §5: restart the debounce on every keystroke.
        _searchDebounce.Stop();
        _searchDebounce.Start();
    }

    private void Filter_Changed(object sender, RoutedEventArgs e)
    {
        if (DocumentList == null) return;
        _ = ReloadAsync();
    }

    private void ToggleDates_Click(object sender, RoutedEventArgs e)
    {
        DateFilters.Visibility = DateFilters.Visibility == Visibility.Visible
            ? Visibility.Collapsed
            : Visibility.Visible;
    }

    private void ClearFilters_Click(object sender, RoutedEventArgs e)
    {
        SearchBox.Text = "";
        TypeFilter.SelectedIndex = 0;
        StatusFilter.SelectedIndex = 0;
        SortBy.SelectedIndex = 0;
        BookmarkedOnly.IsChecked = false;
        ImportFrom.SelectedDate = null;
        ImportTo.SelectedDate = null;
        OpenedFrom.SelectedDate = null;
        OpenedTo.SelectedDate = null;
        ReadFrom.SelectedDate = null;
        ReadTo.SelectedDate = null;
        DateFilters.Visibility = Visibility.Collapsed;
        _ = ReloadAsync();
        _window.SetStatus("Filters cleared.", speak: false);
    }

    private void Open_Click(object sender, RoutedEventArgs e) => OpenSelected();

    private void DocumentList_OnMouseDoubleClick(object sender, System.Windows.Input.MouseButtonEventArgs e) =>
        OpenSelected();

    private void DocumentList_OnKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == System.Windows.Input.Key.Enter)
        {
            OpenSelected();
            e.Handled = true;
        }
    }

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
        // DeleteReport: any files that could not be removed are announced (P1-11).
        var report = _services.Library.DeleteDocument(id);
        _window.SetStatus(report.FilesFailedToDelete > 0
            ? $"Document data deleted, but {report.FilesFailedToDelete} file(s) could not be removed. " +
              "Free up space and delete again, or remove them manually."
            : "Document deleted.");
        Reload();
    }

    private void Share_Click(object sender, RoutedEventArgs e)
    {
        if (SelectedId() is not { } id) return;
        try
        {
            _window.SetStatus("Building searchable PDF…");
            var result = Task.Run(() => _services.Export.BuildSearchablePdf(id)).GetAwaiter().GetResult();
            ExportService.RevealInExplorer(result.FilePath);
            _window.SetStatus(result.UnrepresentableCharacters > 0
                ? $"Export complete, but {result.UnrepresentableCharacters} character(s) could not be " +
                  "embedded and were transcribed. The file is now shown in Explorer."
                : "Export complete. The file is now shown in Explorer.");
        }
        catch (Exception ex)
        {
            _window.SetStatus($"Export failed: {ex.Message}");
        }
    }
}
