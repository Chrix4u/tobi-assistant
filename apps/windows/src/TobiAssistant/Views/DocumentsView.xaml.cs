using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Globalization;
using System.Windows.Automation;
using System.Windows.Media;
using System.Windows.Threading;
using TobiAssistant.Core.Reading;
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
        Loaded += (_, _) => ApplyDatePlaceholders();
        // The list takes whatever height the header rows leave, but never less than one full item;
        // the rows change height when the filter row or the reading dates wrap, so recompute then too.
        LayoutRoot.SizeChanged += (_, _) => UpdateListMaxHeight();
        FilterRow.SizeChanged += (_, _) => UpdateListMaxHeight();
        DateFilters.SizeChanged += (_, _) => UpdateListMaxHeight();
        // On a short window the view scrolls: whatever receives keyboard focus (Tab, arrow keys in
        // the list) is brought into view, so the action buttons can never stay out of sight.
        GotKeyboardFocus += (_, e) => { if (e.NewFocus is FrameworkElement focused && !ReferenceEquals(focused, this)) focused.BringIntoView(); };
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

    /// <summary>The three date filters: (from picker, to picker, label for messages).</summary>
    private (DatePicker From, DatePicker To, string Label)[] DateRanges() => new[]
    {
        (ImportFrom, ImportTo, "Imported dates"),
        (OpenedFrom, OpenedTo, "Last opened dates"),
        (ReadFrom, ReadTo, "Read on dates"),
    };

    private static DateOnly? DayOf(DatePicker picker) =>
        picker.SelectedDate is { } date ? DateOnly.FromDateTime(date) : null;

    private static DateRange RangeOf((DatePicker From, DatePicker To, string Label) range) =>
        new(DayOf(range.From), DayOf(range.To));

    /// <summary>
    /// UI correction 1: every range must be usable before the list is reloaded. A reversed
    /// range ("from" after "to") is explained on screen and to screen readers, the two pickers
    /// are marked, and the previous results stay until the range is fixed.
    /// </summary>
    private bool ValidateDateRanges()
    {
        string? firstError = null;
        foreach (var range in DateRanges())
        {
            var error = RangeOf(range).ValidationError;
            var invalid = error != null;
            if (invalid && firstError == null) firstError = $"{range.Label}: {error}";
            foreach (var picker in new[] { range.From, range.To })
            {
                picker.BorderThickness = new Thickness(invalid ? 2 : 1);
                if (invalid) picker.BorderBrush = (Brush)Application.Current.Resources["Tobi.Danger"];
                else picker.ClearValue(BorderBrushProperty);
                AutomationProperties.SetItemStatus(picker, invalid ? "Invalid date range" : "");
            }
        }
        DateRangeError.Text = firstError ?? "";
        DateRangeError.Visibility = firstError == null ? Visibility.Collapsed : Visibility.Visible;
        if (firstError != null) _window.SetStatus(firstError, speak: false);
        return firstError == null;
    }

    private DocumentQuery? BuildQuery()
    {
        if (!ValidateDateRanges()) return null;

        // Inclusive on both ends: a document read at 23:59 on the "to" date still matches.
        var zone = TimeZoneInfo.Local;
        var (importStart, importEnd) = RangeOf((ImportFrom, ImportTo, "")).ToUnixRange(zone);
        var (openedStart, openedEnd) = RangeOf((OpenedFrom, OpenedTo, "")).ToUnixRange(zone);
        var (readStart, readEnd) = RangeOf((ReadFrom, ReadTo, "")).ToUnixRange(zone);

        var type = (TypeFilter.SelectedItem as ComboBoxItem)?.Tag as string;
        var status = (StatusFilter.SelectedItem as ComboBoxItem)?.Tag as string;
        var sort = (SortBy.SelectedItem as ComboBoxItem)?.Tag as string ?? DocumentQuery.SortRecentlyRead;

        return new DocumentQuery(
            SearchText: string.IsNullOrWhiteSpace(SearchBox.Text) ? null : SearchBox.Text.Trim(),
            SourceType: type is "all" or null ? null : type,
            ImportStartMs: importStart,
            ImportEndMs: importEnd,
            OpenedStartMs: openedStart,
            OpenedEndMs: openedEnd,
            ReadStartMs: readStart,
            ReadEndMs: readEnd,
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
        if (query == null)
        {
            LoadingState.Visibility = Visibility.Collapsed;
            return;
        }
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
        ApplyDatePlaceholders();      // WPF rewrites the placeholder whenever a picker is emptied
        _ = ReloadAsync();
    }

    /// <summary>
    /// The accessible help text of every date field ends with the date format of the
    /// current region, so a screen-reader user hears how to type a date. (The visible
    /// placeholder is shortened by the template; see DateWatermarkConverter.)
    /// </summary>
    private void ApplyDatePlaceholders()
    {
        var format = CultureInfo.CurrentCulture.DateTimeFormat.ShortDatePattern;
        foreach (var picker in new[] { ImportFrom, ImportTo, OpenedFrom, OpenedTo, ReadFrom, ReadTo })
        {
            if (System.Windows.Automation.AutomationProperties.GetHelpText(picker) is { Length: > 0 } help && !help.Contains("format"))
                System.Windows.Automation.AutomationProperties.SetHelpText(picker, help + $" Type a date in the format {format}.");
        }
    }

    /// <summary>Shows or hides the reading-date filters and announces the new state.</summary>
    private void ToggleDates_Click(object sender, RoutedEventArgs e) => SetDateFiltersVisible(DateFilters.Visibility != Visibility.Visible);

    /// <summary>
    /// Caps the list at the height left by the other rows. Inside the page scroller the list is
    /// measured with unlimited height, so without this cap it would grow with the library instead of
    /// scrolling (and would stop virtualizing). Below one full item (72 px) the list stops shrinking
    /// and the page scrolls instead, which keeps the action buttons reachable on short windows.
    /// </summary>
    private void UpdateListMaxHeight()
    {
        var rows = LayoutRoot.RowDefinitions;
        double chrome = 0;
        for (var i = 0; i < rows.Count; i++)
            if (i != ListRow) chrome += rows[i].ActualHeight;          // row heights include the row's margins
        // The scroller's own arranged height, not its ViewportHeight: that property is still 0 when the
        // first size events fire, which left the list at its minimum while the page had room (seen in
        // the 150 % font render). The scroller fills the view, so this is the height to share out.
        var available = PageScroll.ActualHeight - chrome;
        DocumentList.MaxHeight = double.IsNaN(available) || double.IsInfinity(available)
            ? double.PositiveInfinity
            : Math.Max(rows[ListRow].MinHeight, available);
    }

    private const int ListRow = 4;

    private void SetDateFiltersVisible(bool visible)
    {
        DateFilters.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;
        ToggleDatesButton.Content = visible ? "_Hide reading dates" : "_Reading dates…";
        System.Windows.Automation.AutomationProperties.SetItemStatus(ToggleDatesButton, visible ? "Shown" : "Hidden");
        if (visible)
        {
            ValidateDateRanges();
            _window.SetStatus("Reading-date filters shown: imported, last opened and actually read. Each end date is inclusive.", speak: false);
        }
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
        DateRangeError.Visibility = Visibility.Collapsed;
        foreach (var picker in new[] { ImportFrom, ImportTo, OpenedFrom, OpenedTo, ReadFrom, ReadTo })
        {
            picker.ClearValue(BorderBrushProperty);
            picker.BorderThickness = new Thickness(1);
            System.Windows.Automation.AutomationProperties.SetItemStatus(picker, "");
        }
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
