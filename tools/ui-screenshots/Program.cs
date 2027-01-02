using System.IO;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using TobiAssistant.Core.Reading;
using TobiAssistant.Core.Voice;
using TobiAssistant.Windows;
using TobiAssistant.Windows.Services;
using TobiAssistant.Windows.Views;

namespace TobiAssistant.Tools.UiScreenshots;

/// <summary>
/// Windows UI regression renders (Windows UI corrections 1–5). Runs on Windows only:
/// it loads the real application resources and services, builds the real Documents view,
/// main window and Reader with an imported fixture document, checks layout rules
/// (no overlap, single-line date text, field heights, icon alignment, sidebar widths,
/// focusable controls, panel visibility, reading position preserved) and renders each
/// view offscreen to PNG at several window sizes, themes, font scales and pixel
/// densities. The process exit code is non-zero when any check fails.
/// </summary>
internal static class Program
{
    private static readonly List<(string Check, bool Passed, string Detail)> Checks = new();
    private static readonly List<string> Renders = new();
    private static readonly List<string> Notes = new();

    [STAThread]
    private static int Main(string[] args)
    {
        var output = Path.GetFullPath(args.Length > 0 ? args[0] : "screenshots");
        var repoRoot = Path.GetFullPath(args.Length > 1 ? args[1] : Directory.GetCurrentDirectory());
        Directory.CreateDirectory(output);
        string? fatal = null;
        try
        {
            Run(output, repoRoot);
        }
        catch (Exception ex)
        {
            fatal = ex.ToString();
        }

        var report = new StringBuilder();
        report.AppendLine("# Windows UI regression renders — run report");
        report.AppendLine();
        report.AppendLine($"Generated: {DateTimeOffset.UtcNow:u} on {Environment.OSVersion} ({Environment.OSVersion.Platform}), " +
                          $"64-bit process: {Environment.Is64BitProcess}, {Environment.ProcessorCount} processors.");
        report.AppendLine("Rendering: real WPF layout and rendering, offscreen (no window shown), software renderer on the GitHub-hosted Windows runner.");
        report.AppendLine();
        report.AppendLine("## Checks");
        report.AppendLine();
        report.AppendLine("| Check | Result | Detail |");
        report.AppendLine("| --- | --- | --- |");
        foreach (var (check, passed, detail) in Checks)
            report.AppendLine($"| {check} | {(passed ? "PASS" : "**FAIL**")} | {detail.Replace("|", "/")} |");
        report.AppendLine();
        if (Notes.Count > 0)
        {
            report.AppendLine("## Notes");
            report.AppendLine();
            foreach (var n in Notes.Distinct()) report.AppendLine($"- {n}");
        }
        report.AppendLine("## Renders");
        report.AppendLine();
        foreach (var r in Renders) report.AppendLine($"- `{r}`");
        if (fatal != null)
        {
            report.AppendLine();
            report.AppendLine("## Fatal error");
            report.AppendLine();
            report.AppendLine("```");
            report.AppendLine(fatal);
            report.AppendLine("```");
        }
        var failed = Checks.Count(c => !c.Passed) + (fatal == null ? 0 : 1);
        report.AppendLine();
        report.AppendLine($"**{Checks.Count - Checks.Count(c => !c.Passed)} passed, {Checks.Count(c => !c.Passed)} failed" +
                          (fatal == null ? "" : ", fatal error") + ".**");
        File.WriteAllText(Path.Combine(output, "REPORT.md"), report.ToString());
        File.WriteAllText(Path.Combine(output, "report.json"), JsonSerializer.Serialize(new
        {
            generated = DateTimeOffset.UtcNow,
            os = Environment.OSVersion.ToString(),
            checks = Checks.Select(c => new { check = c.Check, passed = c.Passed, detail = c.Detail }),
            renders = Renders,
            fatal
        }, new JsonSerializerOptions { WriteIndented = true }));
        Console.WriteLine(report.ToString());
        try
        {
            var zip = Path.Combine(Path.GetDirectoryName(output)!, "Tobi-Assistant-windows-ui-screenshots.zip");
            if (File.Exists(zip)) File.Delete(zip);
            System.IO.Compression.ZipFile.CreateFromDirectory(output, zip);
        }
        catch (Exception ex) { Console.WriteLine("zip failed: " + ex.Message); }
        return failed == 0 ? 0 : 1;
    }

    // ------------------------------------------------------------------ scenario

    private static string RepoRoot = "";

    private static void Run(string output, string repoRoot)
    {
        RepoRoot = repoRoot;
        var app = new App();
        app.InitializeComponent();
        // The real application runs a dispatcher loop, which installs this synchronization
        // context; without it, awaited continuations run off the UI thread.
        SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext(Dispatcher.CurrentDispatcher));
        TaskScheduler.UnobservedTaskException += (_, e) => Notes.Add("unobserved task exception: " + e.Exception.InnerException?.Message);
        var services = new AppServices();
        typeof(App).GetProperty("Services", BindingFlags.Public | BindingFlags.Static)!.SetValue(null, services);
        services.Settings.Save(s =>
        {
            s.OnboardingDone = true;          // no first-run dialog
            s.TobiScreenEnabled = false;      // no system-wide hooks in the harness
            s.SidebarState = "Expanded";
            s.ReaderPlaybackCollapsed = false;
            s.ReaderOriginalControlsCollapsed = false;
            s.SpeakStatusMessages = false;
        });
        ThemeManager.Apply(ThemeMode.Light, false);
        UiScale.Apply(1.0);

        // A real document with two text pages (no OCR needed): reading on page 2 while the
        // Original view shows page 1 is exactly the reported situation.
        var fixture = Path.Combine(repoRoot, "tests", "fixtures", "native_text.pdf");
        var imported = services.Import.ImportPdf(fixture, new NoProgress());
        var pages = services.Library.GetDocument(imported.DocumentId)?.PageCount ?? 0;
        Check("fixture imported with at least two pages for the page-follow scenario", imported.DocumentId > 0 && pages >= 2, $"document {imported.DocumentId}, pages {pages}");

        var window = new MainWindow { WindowState = WindowState.Normal };
        Pump(300);
        var content = (FrameworkElement)window.Content;

        DocumentsScenarios(output, window, services, content);
        MainWindowScenarios(output, window, content);
        ReaderScenarios(output, window, services, content, imported.DocumentId);

        app.Shutdown();
    }

    private sealed class NoProgress : ImportService.IProgress
    {
        public void Report(string message) { }
    }

    private static void Pump(int milliseconds)
    {
        var frame = new DispatcherFrame();
        var timer = new DispatcherTimer(TimeSpan.FromMilliseconds(milliseconds), DispatcherPriority.Background,
            (_, _) => frame.Continue = false, Dispatcher.CurrentDispatcher);
        timer.Start();
        Dispatcher.PushFrame(frame);
        timer.Stop();
    }

    // ------------------------------------------------------------------ documents

    private static void DocumentsScenarios(string output, MainWindow window, AppServices services, FrameworkElement shellContent)
    {
        var sizes = new[] { (940, 600), (1280, 860), (1920, 1080) };
        foreach (var (w, h) in sizes)
        {
            window.ShowDocuments();
            var view = (DocumentsView)window.CurrentView;
            ShowDateFilters(view);
            Pump(800);
            var name = $"documents-dates-{w}x{h}-light";
            // layout first: positions are only meaningful once the view's visual tree is built
            Render(shellContent, w, h, 1.0, output, name);
            Renders.Add($"{name}.png");
            var listHeight = Bounds(ListOf(view), view).Height;

            var listBox = (ListBox)ListOf(view);
            Check($"{name}: the document list shows the imported document", listBox.Items.Count >= 1, $"{listBox.Items.Count} item(s)");
            var filterRow = (FrameworkElement)view.FindName("FilterRow");
            var dateFilters = (FrameworkElement)view.FindName("DateFilters");
            var filter = Bounds(filterRow, view);
            var dates = Bounds(dateFilters, view);
            Check($"{name}: reading dates have their own layout row",
                Grid.GetRow(dateFilters) == 3 && Grid.GetRow(filterRow) == 2, $"row {Grid.GetRow(dateFilters)} vs filter row {Grid.GetRow(filterRow)}");
            Check($"{name}: filter row and reading dates do not overlap", filter.Bottom <= dates.Top + 0.5,
                $"filter row bottom {filter.Bottom:0.#}, dates top {dates.Top:0.#}");
            Check($"{name}: reading dates do not cover the document list", dates.Bottom <= Bounds(ListOf(view), view).Top + 0.5,
                $"dates bottom {dates.Bottom:0.#}, list top {Bounds(ListOf(view), view).Top:0.#}");
            // 940 × 600 is the smallest window with the navigation expanded and the reading dates
            // shown: the filter row wraps to two lines and the three date groups stack, so the list
            // shows one item at a time. Everything larger keeps at least two items in view.
            var minList = w <= 940 ? 72 : 120;
            Check($"{name}: document list stays usable (height ≥ {minList})", listHeight >= minList, $"list height {listHeight:0.#}");
            if (w <= 940)
            {
                var firstItem = listBox.Items.Count > 0 ? (ListBoxItem)listBox.ItemContainerGenerator.ContainerFromIndex(0) : null;
                Check($"{name}: a full document row fits in the list", firstItem != null && Bounds(firstItem, view).Height <= listHeight + 0.5,
                    firstItem == null ? "no row" : $"row {Bounds(firstItem, view).Height:0.#} px in a {listHeight:0.#} px list");
            }
            Check($"{name}: no control is clipped on the right",
                Descendants<DatePicker>(view).All(p => Bounds(p, view).Right <= view.ActualWidth + 0.5),
                $"view width {view.ActualWidth:0.#}, rightmost picker {Descendants<DatePicker>(view).Select(p => Bounds(p, view).Right).DefaultIfEmpty(0).Max():0.#}");
            foreach (var picker in Descendants<DatePicker>(view))
            {
                var label = System.Windows.Automation.AutomationProperties.GetName(picker);
                var box = Bounds(picker, view);
                Check($"{name}: picker “{label}” is at least 40 px high and 210 px wide", box.Height >= 40 && box.Width >= 210,
                    $"{box.Width:0.#} × {box.Height:0.#}");
                var text = picker.Template?.FindName("PART_TextBox", picker) as DatePickerTextBox;
                var button = picker.Template?.FindName("PART_Button", picker) as Button;
                if (text == null || button == null) { Check($"{name}: picker “{label}” template parts", false, "PART_TextBox / PART_Button missing"); continue; }
                var textBounds = Bounds(text, view);
                var buttonBounds = Bounds(button, view);
                Check($"{name}: picker “{label}” date text stays on one line", textBounds.Height <= box.Height && IsSingleLine(text),
                    $"text box {textBounds.Height:0.#} px, picker {box.Height:0.#} px");
                Check($"{name}: picker “{label}” calendar button fills the field height and is centred",
                    Math.Abs(buttonBounds.Height - (box.Height - 2)) <= 1.5 && Math.Abs(buttonBounds.Top - box.Top - 1) <= 1.5,
                    $"button {buttonBounds.Height:0.#} px at top {buttonBounds.Top - box.Top:0.#}, field {box.Height:0.#} px");
                Check($"{name}: picker “{label}” calendar button sits flush at the right edge",
                    Math.Abs(box.Right - buttonBounds.Right - 3) <= 1.5,
                    $"gap {box.Right - buttonBounds.Right:0.#} px (border + padding = 3)");
                var watermark = FindByName<TextBlock>(text, "WatermarkText");
                Check($"{name}: picker “{label}” placeholder never wraps", watermark != null && watermark.TextWrapping == TextWrapping.NoWrap,
                    watermark == null ? "watermark text not found" : $"wrapping {watermark.TextWrapping}, text “{watermark.Text}”");
            }
        }

        // "Hide reading dates" is the one-keystroke way to a longer list at the minimum window size
        // (narrowing the navigation alone is not enough there: the date groups still stack).
        {
            var small = (DocumentsView)window.CurrentView;
            ShowDateFilters(small);
            window.ApplySidebar(SidebarState.Expanded, announce: false);
            HideDateFilters(small);
            var hidden = ListHeightAt(shellContent, 940, 600, small, output, "documents-no-dates-940x600");
            Check("hiding the reading dates at 940 × 600 gives the list at least 120 px", hidden >= 120, $"list height {hidden:0.#}");
            Check("with the dates hidden the page does not scroll at 940 × 600",
                ((ScrollViewer)small.FindName("PageScroll")).ScrollableHeight <= 0, "scrollable");
            ShowDateFilters(small);

            // 940 × 480: the minimum window height (a 1080p display at 200 % scaling offers about
            // 960 × 540). Nothing may be clipped: the list keeps one full item and the page scrolls.
            var page = (ScrollViewer)small.FindName("PageScroll");
            ListHeightAt(shellContent, 940, 480, small, output, "documents-dates-940x480-top");
            Pump(150);
            ListHeightAt(shellContent, 940, 480, small, output, "documents-dates-940x480-top");   // after the list cap has settled
            var shortList = Bounds(ListOf(small), small).Height;
            Check("at 940 × 480 the list still shows a full item (height ≥ 72)", shortList >= 72, $"list height {shortList:0.#}");
            Check("at 940 × 480 the page scrolls instead of clipping the action buttons", page.ScrollableHeight > 0 && page.ExtentHeight > page.ViewportHeight,
                $"viewport {page.ViewportHeight:0.#} px, extent {page.ExtentHeight:0.#} px");
            var actions = (FrameworkElement)small.FindName("ActionsRow");
            page.ScrollToEnd();
            Pump(120);
            Render(shellContent, 940, 480, 1.0, output, "documents-dates-940x480-scrolled");
            Renders.Add("documents-dates-940x480-scrolled.png");
            var actionsBounds = Bounds(actions, page);
            Check("at 940 × 480 the action buttons are reachable by scrolling", actionsBounds.Bottom <= page.ActualHeight + 0.5,
                $"actions bottom at {actionsBounds.Bottom:0.#} px in a {page.ActualHeight:0.#} px viewport after scrolling");
            var navScroll = Descendants<ScrollViewer>((FrameworkElement)window.FindName("Sidebar")).First();
            Check("at 940 × 480 the sidebar navigation scrolls and keeps its footer", navScroll.ScrollableHeight > 0 &&
                ((FrameworkElement)window.FindName("SidebarFooter")).Shown() &&
                Bounds((FrameworkElement)window.FindName("SidebarFooter"), (FrameworkElement)window.FindName("Sidebar")).Bottom <= ((FrameworkElement)window.FindName("Sidebar")).ActualHeight + 0.5,
                $"navigation viewport {navScroll.ViewportHeight:0.#} px, extent {navScroll.ExtentHeight:0.#} px");
            page.ScrollToTop();
            ListHeightAt(shellContent, 1280, 860, small, output);
        }

        // A library of 30 documents: the LIST scrolls inside the space the header rows leave; the
        // page itself must not grow with the library (the list cap is computed after layout).
        {
            for (var i = 0; i < 30; i++) services.Import.ImportPdf(Path.Combine(RepoRoot, "tests", "fixtures", "native_text.pdf"), new NoProgress());
            window.ShowDocuments();
            var library = (DocumentsView)window.CurrentView;
            ShowDateFilters(library);
            Pump(900);
            ListHeightAt(shellContent, 1280, 860, library, output, "documents-library30-1280x860");
            Pump(150);
            ListHeightAt(shellContent, 1280, 860, library, output, "documents-library30-1280x860");
            var page = (ScrollViewer)library.FindName("PageScroll");
            var list = (ListBox)ListOf(library);
            var listScroll = Descendants<ScrollViewer>(list).FirstOrDefault();
            Check("a 30-document library lists every document", list.Items.Count >= 30, $"{list.Items.Count} items");
            Check("a 30-document library scrolls inside the list, not the page",
                page.ScrollableHeight <= 0 && listScroll != null && listScroll.ScrollableHeight > 0 && Bounds(list, library).Height >= 120,
                $"page scrollable {page.ScrollableHeight:0.#} px, list scrollable {listScroll?.ScrollableHeight ?? -1:0.#} px, list height {Bounds(list, library).Height:0.#} px");
            window.ShowDocuments();      // the scenarios below continue on the 31-document library
        }

        // A chosen date must appear in the field, on one line (long date pattern = the longest form).
        // The panel is laid out BEFORE the date is set — the user only ever types into a visible,
        // laid-out field (a value set while the picker has never been laid out is not displayed; the
        // app never sets date values programmatically, it only clears them).
        var typed = (DocumentsView)window.CurrentView;
        ShowDateFilters(typed);
        ListHeightAt(shellContent, 940, 600, typed, output);
        foreach (var picker in Descendants<DatePicker>(typed))
        {
            picker.SelectedDateFormat = DatePickerFormat.Long;
            picker.SelectedDate = new DateTime(2027, 12, 31);
        }
        Pump(900);
        Render(shellContent, 940, 600, 1.0, output, "documents-dates-940x600-typed");
        Renders.Add("documents-dates-940x600-typed.png");
        foreach (var picker in Descendants<DatePicker>(typed))
        {
            var text = picker.Template?.FindName("PART_TextBox", picker) as DatePickerTextBox;
            var shown = text?.Text ?? "";
            var label = System.Windows.Automation.AutomationProperties.GetName(picker);
            Check($"a chosen date is shown in the field ({label})",
                picker.SelectedDate.HasValue && shown.Length > 0 && DateTime.Parse(shown) == new DateTime(2027, 12, 31) && text != null && TextIsHosted(text),
                $"“{shown}”, text view {(text != null && TextIsHosted(text) ? "hosted" : "NOT hosted")}");
            Check($"chosen dates stay on one line ({label})", text != null && IsSingleLine(text),
                text == null ? "no text box" : $"“{shown}” in {Bounds(text, typed).Height:0.#} px");
            var fieldBox = Bounds(picker, typed);
            Check($"a long date does not widen the field ({label})", fieldBox.Width <= 210.5 && fieldBox.Right <= typed.ActualWidth + 0.5,
                $"{fieldBox.Width:0.#} px wide, right edge {fieldBox.Right:0.#} px in a {typed.ActualWidth:0.#} px view");
            picker.SelectedDateFormat = DatePickerFormat.Short;
            picker.SelectedDate = null;
        }
        Pump(500);
        foreach (var picker in Descendants<DatePicker>(typed))
        {
            var watermark = FindByName<TextBlock>(picker, "WatermarkText");
            var label = System.Windows.Automation.AutomationProperties.GetName(picker);
            Check($"empty fields keep a text view for typing ({label})", picker.Template?.FindName("PART_TextBox", picker) is DatePickerTextBox emptyText && TextIsHosted(emptyText), "text view not hosted");
            Check($"empty fields show the “Select a date” placeholder ({label})",
                watermark != null && watermark.Text == "Select a date" && watermark.Opacity > 0.5,
                watermark == null ? "no watermark" : $"“{watermark.Text}”, opacity {watermark.Opacity:0.#}");
        }

        // Reversed range: explained, marked, not silently matched against nothing.
        var from = (DatePicker)typed.FindName("ReadFrom");
        var to = (DatePicker)typed.FindName("ReadTo");
        from.SelectedDate = new DateTime(2027, 1, 10);
        to.SelectedDate = new DateTime(2027, 1, 2);
        Pump(900);
        var error = (TextBlock)typed.FindName("DateRangeError");
        Check("reversed range is reported", error.Shown() && (error.Text ?? "").Contains("before"), error.Text ?? "");
        Check("reversed range marks both pickers", from.BorderThickness.Left >= 2 && to.BorderThickness.Left >= 2,
            $"border {from.BorderThickness.Left}/{to.BorderThickness.Left}");
        Render(shellContent, 1280, 860, 1.0, output, "documents-dates-1280x860-reversed-range");
        Renders.Add("documents-dates-1280x860-reversed-range.png");
        from.SelectedDate = null; to.SelectedDate = null; Pump(300);
        Check("fixed range clears the message", !error.Shown(), error.Text ?? "");

        // Themes, font scale and pixel density.
        foreach (var (theme, file) in new[] { (ThemeMode.Dark, "documents-dates-1280x860-dark"), (ThemeMode.HighContrast, "documents-dates-1280x860-highcontrast") })
        {
            ThemeManager.Apply(theme, false);
            window.ShowDocuments();
            var view = (DocumentsView)window.CurrentView;
            ShowDateFilters(view);
            Pump(600);
            Render(shellContent, 1280, 860, 1.0, output, file);
            Renders.Add($"{file}.png");
        }
        ThemeManager.Apply(ThemeMode.Light, false);

        foreach (var (scale, w, h) in new[] { (1.5, 1280, 860), (2.0, 1920, 1080) })
        {
            UiScale.Apply(scale);
            window.ApplySidebar(SidebarState.Expanded, announce: false);      // as the Settings slider does (MainWindow.ApplyFontScale)
            window.ShowDocuments();
            var view = (DocumentsView)window.CurrentView;
            ShowDateFilters(view);
            Pump(600);
            var file = $"documents-dates-{w}x{h}-fontscale{scale:0.0}";
            Render(shellContent, w, h, 1.0, output, file);
            Renders.Add($"{file}.png");
            var listHeight = Bounds(ListOf(view), view).Height;
            Check($"{file}: document list stays usable at {scale:0%} font", listHeight >= 100, $"list height {listHeight:0.#}");
            foreach (var picker in Descendants<DatePicker>(view))
            {
                var text = picker.Template?.FindName("PART_TextBox", picker) as DatePickerTextBox;
                Check($"{file}: picker text stays on one line at {scale:0%} font", text != null && IsSingleLine(text), text?.Text ?? "");
            }
            Check($"{file}: no date field is clipped on the right at {scale:0%} font",
                Descendants<DatePicker>(view).All(p => Bounds(p, view).Right <= view.ActualWidth + 0.5),
                $"view width {view.ActualWidth:0.#}, rightmost field {Descendants<DatePicker>(view).Select(p => Bounds(p, view).Right).DefaultIfEmpty(0).Max():0.#}");
            // The font scale must reach every interface text: tool buttons (fixed 15 pt before this
            // correction), the navigation width (so full labels are not clipped) and the fields.
            var toggleText = Descendants<FrameworkElement>((Button)view.FindName("ToggleDatesButton")).FirstOrDefault(d => d is TextBlock || d.GetType().Name == "AccessText");
            Check($"{file}: toolbar buttons follow the font scale", toggleText != null && System.Windows.Documents.TextElement.GetFontSize(toggleText) >= 15 * scale - 0.5,
                toggleText == null ? "no text element" : $"{System.Windows.Documents.TextElement.GetFontSize(toggleText):0.#} pt ({toggleText.GetType().Name}), expected ≥ {15 * scale:0.#}");
            var column = (ColumnDefinition)window.FindName("SidebarColumn");
            Check($"{file}: the navigation widens with the font so its labels are not clipped", Math.Abs(column.ActualWidth - 240 * scale) < 0.5,
                $"{column.ActualWidth:0.#} px, expected {240 * scale:0.#} px");
            var navLabel = Descendants<FrameworkElement>((Button)window.FindName("NavDocuments")).FirstOrDefault(d => d is TextBlock || d.GetType().Name == "AccessText");
            Check($"{file}: the full navigation labels fit at {scale:0%} font", navLabel != null && Bounds(navLabel, (FrameworkElement)window.FindName("Sidebar")).Right <= column.ActualWidth + 0.5,
                navLabel == null ? "no label" : $"label right edge {Bounds(navLabel, (FrameworkElement)window.FindName("Sidebar")).Right:0.#} px in a {column.ActualWidth:0.#} px column");
        }
        UiScale.Apply(1.0);
        window.ApplySidebar(SidebarState.Expanded, announce: false);

        window.ShowDocuments();
        var densityView = (DocumentsView)window.CurrentView;
        ShowDateFilters(densityView);
        Pump(600);
        Render(shellContent, 1280, 860, 2.0, output, "documents-dates-1280x860-density200");
        Renders.Add("documents-dates-1280x860-density200.png (200 % pixel density: what a 192-DPI display shows for the same 1280 × 860 layout)");
    }

    private static FrameworkElement ListOf(DocumentsView view) => (FrameworkElement)view.FindName("DocumentList");

    private static void ShowDateFilters(DocumentsView view)
    {
        // The button toggles: only click it when the panel is hidden (the earlier runs clicked a
        // second time and hid the very panel they were about to inspect).
        var panel = (FrameworkElement)view.FindName("DateFilters");
        if (panel.Visibility == Visibility.Visible) return;
        ((Button)view.FindName("ToggleDatesButton")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
    }

    private static void HideDateFilters(DocumentsView view)
    {
        var panel = (FrameworkElement)view.FindName("DateFilters");
        if (panel.Visibility != Visibility.Visible) return;
        ((Button)view.FindName("ToggleDatesButton")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
    }

    /// <summary>Height of the document list at a given window size (the view is laid out by rendering).</summary>
    private static double ListHeightAt(FrameworkElement shellContent, int w, int h, DocumentsView view, string output, string? render = null)
    {
        if (render != null) { Render(shellContent, w, h, 1.0, output, render); Renders.Add($"{render}.png"); }
        else Render(shellContent, w, h, 1.0, output, "_probe");
        File.Delete(Path.Combine(output, "_probe.png"));
        return Bounds(ListOf(view), view).Height;
    }

    private static bool IsSingleLine(DatePickerTextBox text)
    {
        // PART_ContentHost is the ScrollViewer a WPF TextBox draws its text view into; without it
        // the field renders blank whatever the Text property says (the typed-date render caught that).
        var viewer = text.Template?.FindName("PART_ContentHost", text) as ScrollViewer;
        if (viewer == null || !HasTextView(viewer)) return false;
        var lineHeight = Math.Ceiling(text.FontSize * 1.6);
        return viewer.ExtentHeight > 0 && viewer.ExtentHeight <= lineHeight * 1.35 &&
               (text.Text.Length == 0 || viewer.ExtentWidth > 0);
    }

    /// <summary>The text view is hosted in the field's content host, so the text is really drawn.</summary>
    private static bool TextIsHosted(DatePickerTextBox text) =>
        text.Template?.FindName("PART_ContentHost", text) is ScrollViewer viewer && HasTextView(viewer) && viewer.ExtentHeight > 0;

    /// <summary>The TextBox's text view (TextBoxView) is the content of the host scroller.</summary>
    private static bool HasTextView(ScrollViewer viewer) =>
        viewer.Content != null || Descendants<DependencyObject>(viewer).Any(d => d.GetType().Name == "TextBoxView");

    // ------------------------------------------------------------------ main window / sidebar

    private static void MainWindowScenarios(string output, MainWindow window, FrameworkElement shellContent)
    {
        foreach (var (state, width) in new[] { (SidebarState.Expanded, 240), (SidebarState.Compact, 96), (SidebarState.Hidden, 0) })
        {
            window.ShowDocuments();
            var view = (DocumentsView)window.CurrentView;
            ShowDateFilters(view);
            Pump(500);
            foreach (var (w, h) in new[] { (940, 600), (1280, 860) })
            {
                window.ApplySidebar(state, announce: false);
                Pump(150);
                var name = $"mainwindow-{state.ToString().ToLowerInvariant()}-{w}x{h}";
                Render(shellContent, w, h, 1.0, output, name);
                Renders.Add($"{name}.png");
                var column = (ColumnDefinition)window.FindName("SidebarColumn");
                Check($"{name}: sidebar column is {width} px", Math.Abs(column.ActualWidth - width) < 0.5, $"{column.ActualWidth:0.#} px");
                var content = (FrameworkElement)window.FindName("NavHost");
                Check($"{name}: content area takes the released width", Math.Abs(Bounds(content, shellContent).Left - width - 16) < 1.5,
                    $"content starts at {Bounds(content, shellContent).Left:0.#} px (sidebar {width} + 16 margin), content width {content.ActualWidth:0.#}");
                var nav = new[] { "NavHome", "NavDocuments", "NavReader", "NavHelp", "NavBraille", "NavSettings" };
                var visible = nav.Select(n => (Button)window.FindName(n)).Where(b => b.Shown()).ToList();
                if (state == SidebarState.Hidden)
                    Check($"{name}: no navigation button is visible or holds focus when hidden", visible.Count == 0 &&
                        nav.Select(n => (Button)window.FindName(n)).All(b => !b.Shown() && !b.IsKeyboardFocusWithin),
                        $"{visible.Count} visible");
                else
                {
                    Check($"{name}: all six navigation buttons are present", visible.Count == 6, $"{visible.Count} visible");
                    Check($"{name}: navigation buttons keep full accessible names", nav.All(n =>
                        !string.IsNullOrEmpty(System.Windows.Automation.AutomationProperties.GetName((Button)window.FindName(n)))),
                        string.Join(", ", nav.Select(n => System.Windows.Automation.AutomationProperties.GetName((Button)window.FindName(n)))));
                    if (state == SidebarState.Compact)
                        Check($"{name}: compact buttons fit the 96 px rail", visible.All(b => Bounds(b, shellContent).Right <= width + 0.5),
                            string.Join(", ", visible.Select(b => $"{Bounds(b, shellContent).Right:0.#}")));
                }
                Check($"{name}: the sidebar toggle is reachable outside the sidebar",
                    ((Button)window.FindName("SidebarToggle")).Shown() && Bounds((Button)window.FindName("SidebarToggle"), shellContent).Top > 0,
                    "toggle in the status bar");
                var toggle = (Button)window.FindName("SidebarToggle");
                Check($"{name}: toggle announces the state through its item status",
                    System.Windows.Automation.AutomationProperties.GetItemStatus(toggle) == state.ToString(),
                    System.Windows.Automation.AutomationProperties.GetItemStatus(toggle));
            }
        }

        // The remembered state survives a new main window.
        window.ApplySidebar(SidebarState.Compact, announce: false);
        var reloaded = SidebarStates.Parse(window.AppSettings.SidebarState);
        Check("sidebar state is remembered in settings", reloaded == SidebarState.Compact, reloaded.ToString());
        window.ApplySidebar(SidebarState.Expanded, announce: false);
    }

    // ------------------------------------------------------------------ reader

    private static void ReaderScenarios(string output, MainWindow window, AppServices services, FrameworkElement shellContent, long documentId)
    {
        window.ShowReader(documentId);
        var reader = (ReaderView)window.CurrentView;
        Pump(600);
        var speechBefore = (services.Speaker.IsReading, services.Speaker.IsPaused());

        // Reading moves to page 2 (voice "page two"); the Original view must follow.
        reader.ExecuteVoice(VoiceCommandId.GoToPage, "2");
        Check("reading position is on page 2", reader.ReadingPage == 1, $"reading page {reader.ReadingPage + 1}");
        var modeOriginal = (RadioButton)reader.FindName("ModeOriginal");
        modeOriginal.IsChecked = true;
        Pump(400);
        Check("Original view shows the page being read (page 2)", reader.OriginalViewPage == 1 && !reader.OriginalViewIsDetached,
            $"viewed page {reader.OriginalViewPage + 1}, reading page {reader.ReadingPage + 1}");
        var pageLabel = (TextBlock)reader.FindName("OriginalPageLabel");
        Check("page indicator reads “page 2 of 2” while following", pageLabel.Text?.ToLowerInvariant().Contains("page 2 of 2") == true, pageLabel.Text ?? "");
        var name = "reader-original-following-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Pump(150);
        Render(shellContent, 1280, 860, 1.0, output, name);       // second pass: captures the fit-to-width applied after layout
        Renders.Add($"{name}.png");
        var pageImage = (System.Windows.Controls.Image)reader.FindName("OriginalImage");
        var pageScroll = (ScrollViewer)reader.FindName("OriginalScroll");
        var shownWidth = reader.OriginalViewScale * pageImage.Width;
        Check("the original page opens fitting the view width (not clipped behind a horizontal scrollbar)",
            pageScroll.ViewportWidth > 0 && shownWidth <= pageScroll.ViewportWidth + 1 && shownWidth >= pageScroll.ViewportWidth * 0.6,
            $"page shown {shownWidth:0.#} px wide in a {pageScroll.ViewportWidth:0.#} px view (scale {reader.OriginalViewScale:0.00})");

        // Manual browsing is intentional and distinguished from the reading position.
        ((Button)reader.FindName("OriginalPrevPage")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Pump(300);
        Check("manual browsing shows the chosen page (page 1)", reader.OriginalViewPage == 0, $"viewed page {reader.OriginalViewPage + 1}");
        Check("manual browsing detaches the view from the reading position", reader.OriginalViewIsDetached && reader.ReadingPage == 1,
            $"detached {reader.OriginalViewIsDetached}, reading page {reader.ReadingPage + 1}");
        Check("the page indicator is never truncated (detached state, seven controls in the bar)",
            pageLabel.ActualWidth + pageLabel.Margin.Right + 0.5 >= pageLabel.DesiredSize.Width,   // DesiredSize includes the margin
            $"shown {pageLabel.ActualWidth:0.#} px of {pageLabel.DesiredSize.Width - pageLabel.Margin.Right:0.#} px: “{pageLabel.Text}”");
        Check("detached view says which page is viewed and which is read",
            pageLabel.Text?.ToLowerInvariant().Contains("viewing page 1 of 2") == true && pageLabel.Text.ToLowerInvariant().Contains("reading is on page 2"), pageLabel.Text ?? "");
        Check("“Return to reading page” appears only when detached", ((Button)reader.FindName("ReturnToReadingPage")).Shown(), "visible");
        name = "reader-original-detached-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Renders.Add($"{name}.png");

        // While detached, the reading moving on does not pull the view away.
        reader.ExecuteVoice(VoiceCommandId.GoToPage, "1");
        Pump(200);
        Check("reading coming back to the viewed page re-attaches the view", !reader.OriginalViewIsDetached && reader.OriginalViewPage == 0,
            $"detached {reader.OriginalViewIsDetached}, viewed {reader.OriginalViewPage + 1}, reading {reader.ReadingPage + 1}");
        ((Button)reader.FindName("OriginalNextPage")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Pump(200);
        Check("browsing away again detaches", reader.OriginalViewIsDetached, $"viewed {reader.OriginalViewPage + 1}, reading {reader.ReadingPage + 1}");
        ((Button)reader.FindName("ReturnToReadingPage")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Pump(200);
        Check("Return to reading page shows the reading page and follows again", !reader.OriginalViewIsDetached && reader.OriginalViewPage == reader.ReadingPage,
            $"viewed {reader.OriginalViewPage + 1}, reading {reader.ReadingPage + 1}");

        // Follow off: reading never changes the viewed page.
        var follow = (CheckBox)reader.FindName("FollowReading");
        follow.IsChecked = false;
        reader.ExecuteVoice(VoiceCommandId.GoToPage, "2");
        Pump(200);
        Check("with Follow reading off the viewed page stays", reader.OriginalViewPage == 0 && reader.ReadingPage == 1,
            $"viewed {reader.OriginalViewPage + 1}, reading {reader.ReadingPage + 1}");
        follow.IsChecked = true;
        Pump(200);
        Check("switching Follow reading back on returns to the reading page", reader.OriginalViewPage == reader.ReadingPage,
            $"viewed {reader.OriginalViewPage + 1}, reading {reader.ReadingPage + 1}");

        // Collapsible panels: position, highlight and speech untouched.
        var sentenceBefore = reader.HighlightedSentence;
        var pageBefore = reader.ReadingPage;
        reader.SetPlaybackCollapsed(true, announce: false);
        reader.SetOriginalControlsCollapsed(true, announce: false);
        Pump(200);
        Check("collapsed playback keeps a visible play/pause and stop control", ((Button)reader.FindName("PlayButton")).Shown() && ((Button)reader.FindName("StopButton")).Shown(), "visible");
        Check("collapsed playback keeps a visible expand button", ((Button)reader.FindName("PlaybackToggle")).Shown(), "visible");
        Check("playback panel is collapsed", !((FrameworkElement)reader.FindName("PlaybackPanel")).Shown(), "collapsed");
        Check("original page controls are collapsed but the page indicator stays",
            !((FrameworkElement)reader.FindName("OriginalControlsPanel")).Shown() && ((TextBlock)reader.FindName("OriginalPageLabel")).Shown(), "ok");
        Check("collapsing panels preserves the reading position", reader.ReadingPage == pageBefore, $"page {reader.ReadingPage + 1}");
        Check("collapsing panels preserves the highlighted sentence", reader.HighlightedSentence == sentenceBefore, $"sentence {reader.HighlightedSentence}");
        Check("collapsing panels does not change speech playback", (services.Speaker.IsReading, services.Speaker.IsPaused()) == speechBefore,
            $"reading {services.Speaker.IsReading} (speech is not started in the harness: the CI runner has no audio device)");
        name = "reader-original-panels-collapsed-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Renders.Add($"{name}.png");

        // Distraction-free reading.
        reader.SetDistractionFree(true, announce: false);
        Pump(300);
        Check("distraction-free hides the toolbar", !((FrameworkElement)reader.FindName("Toolbar")).Shown(), "hidden");
        Check("distraction-free keeps play/pause and a visible exit control",
            ((Button)reader.FindName("PlayButton")).Shown() && ((Button)reader.FindName("ExitDistractionFree")).Shown(), "visible");
        Check("distraction-free preserves the reading position and highlight",
            reader.ReadingPage == pageBefore && reader.HighlightedSentence == sentenceBefore, $"page {reader.ReadingPage + 1}, sentence {reader.HighlightedSentence}");
        name = "reader-original-distraction-free-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Renders.Add($"{name}.png");
        ((RadioButton)reader.FindName("ModeReading")).IsChecked = true;
        Pump(300);
        name = "reader-reading-distraction-free-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Renders.Add($"{name}.png");
        reader.SetDistractionFree(false, announce: false);
        reader.SetPlaybackCollapsed(false, announce: false);
        reader.SetOriginalControlsCollapsed(false, announce: false);
        Pump(300);
        Check("leaving distraction-free restores the toolbar", ((FrameworkElement)reader.FindName("Toolbar")).Shown(), "visible");
        name = "reader-reading-full-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Renders.Add($"{name}.png");

        // Smallest supported window (940 × 600): the reading area must remain usable.
        Render(shellContent, 940, 600, 1.0, output, "reader-reading-full-940x600");
        Renders.Add("reader-reading-full-940x600.png");
        var textHeight = Bounds((FrameworkElement)reader.FindName("DocViewer"), reader).Height;
        Check("reading area stays usable at 940 × 600 (≥ 200 px)", textHeight >= 200, $"text area {textHeight:0.#} px");

        // 940 × 480 (minimum height, a 1080p display at 200 % scaling): with the playback panel
        // collapsed — its own control, or Control+Shift+P — the text keeps at least 200 px.
        Render(shellContent, 940, 480, 1.0, output, "reader-reading-full-940x480");
        Renders.Add("reader-reading-full-940x480.png");
        var expandedText = Bounds((FrameworkElement)reader.FindName("DocViewer"), reader).Height;
        Check("at 940 × 480 the reading area is still shown with every panel open (≥ 100 px)", expandedText >= 100,
            $"text area {expandedText:0.#} px with the playback panel open");
        reader.SetPlaybackCollapsed(true, announce: false);       // its own toggle, or Control+Shift+P
        Pump(150);
        name = "reader-reading-compact-940x480";
        Render(shellContent, 940, 480, 1.0, output, name);
        Renders.Add($"{name}.png");
        var shortText = Bounds((FrameworkElement)reader.FindName("DocViewer"), reader).Height;
        Check("at 940 × 480 the reading area stays usable (≥ 200 px) with the playback panel collapsed", shortText >= 200,
            $"text area {shortText:0.#} px");
        reader.SetPlaybackCollapsed(false, announce: false);
        Pump(150);

        ThemeManager.Apply(ThemeMode.HighContrast, false);
        name = "reader-reading-highcontrast-1280x860";
        Render(shellContent, 1280, 860, 1.0, output, name);
        Renders.Add($"{name}.png");
        ThemeManager.Apply(ThemeMode.Light, false);
    }

    // ------------------------------------------------------------------ helpers

    private static void Check(string check, bool passed, string detail) => Checks.Add((check, passed, detail));

    /// <summary>Shown = the element and every ancestor up to the view are Visible. (IsVisible is
    /// always false here: the window is never shown in this harness.)</summary>
    private static bool Shown(DependencyObject? element)
    {
        for (var d = element; d != null; d = d is Visual or System.Windows.Media.Media3D.Visual3D ? VisualTreeHelper.GetParent(d) : LogicalTreeHelper.GetParent(d))
            if (d is UIElement { Visibility: not Visibility.Visible }) return false;
        return true;
    }

    private static bool Shown(this UIElement element) => Shown((DependencyObject)element);

    private static T? FindByName<T>(DependencyObject root, string name) where T : FrameworkElement
    {
        if (root is T t && t.Name == name) return t;
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var found = FindByName<T>(VisualTreeHelper.GetChild(root, i), name);
            if (found != null) return found;
        }
        return null;
    }

    private static List<T> Descendants<T>(DependencyObject root) where T : DependencyObject
    {
        var list = new List<T>();
        if (root is T t) list.Add(t);
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++) list.AddRange(Descendants<T>(VisualTreeHelper.GetChild(root, i)));
        return list;
    }

    private static Rect Bounds(FrameworkElement element, Visual root)
    {
        // Walk up to the requested root ourselves: tolerant of template boundaries and of
        // elements that are only logically parented (the view's named controls before the
        // first layout pass).
        var visual = element as Visual;
        while (visual != null && visual != root && VisualTreeHelper.GetParent(visual) != null) visual = VisualTreeHelper.GetParent(visual) as Visual;
        if (visual != root)
        {
            // fall back to the common shell root
            var point = element.TranslatePoint(new Point(0, 0), (UIElement)root);
            return new Rect(point, new Size(element.ActualWidth, element.ActualHeight));
        }
        return element.TransformToAncestor(root).TransformBounds(new Rect(0, 0, element.ActualWidth, element.ActualHeight));
    }

    private static void Render(FrameworkElement element, int width, int height, double density, string output, string name)
    {
        element.Width = width;
        element.Height = height;
        element.Measure(new Size(width, height));
        element.Arrange(new Rect(0, 0, width, height));
        element.UpdateLayout();
        var dpi = 96 * density;
        var bitmap = new RenderTargetBitmap((int)Math.Round(width * density), (int)Math.Round(height * density), dpi, dpi, PixelFormats.Pbgra32);
        bitmap.Render(element);
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(bitmap));
        using var stream = File.Create(Path.Combine(output, name + ".png"));
        encoder.Save(stream);
    }
}
