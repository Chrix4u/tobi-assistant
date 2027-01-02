using System;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using TobiAssistant.Core;

namespace TobiAssistant.Windows.Views;

/// <summary>Private, offline passage discovery with jump-to-source navigation.</summary>
public sealed class DocumentInsightsWindow : Window
{
    private readonly TobiDocument _document;
    private readonly SentenceIndex _index;
    private readonly TextBox _query = new() { MinHeight = 44, TextWrapping = TextWrapping.Wrap };
    private readonly TextBlock _status = new() { TextWrapping = TextWrapping.Wrap };
    private readonly StackPanel _results = new();
    private readonly Button _find = new() { Content = "_Find passages" };
    private readonly Button _overview = new() { Content = "_Page openings" };
    private int _revision;
    public int? SelectedGlobalIndex { get; private set; }

    public DocumentInsightsWindow(TobiDocument document, SentenceIndex index)
    {
        _document = document; _index = index;
        Title = "Document insights (offline)";
        Width = Math.Min(740, SystemParameters.WorkArea.Width);
        Height = Math.Min(640, SystemParameters.WorkArea.Height);
        MinWidth = 280; MinHeight = 240;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        SetResourceReference(BackgroundProperty, "Tobi.Surface");
        SetResourceReference(ForegroundProperty, "Tobi.Text");
        SetResourceReference(FontSizeProperty, "Tobi.BaseFontSize");
        var root = new DockPanel { Margin = new Thickness(12) };
        var close = new Button { Content = "_Close", IsCancel = true, HorizontalAlignment = HorizontalAlignment.Right };
        DockPanel.SetDock(close, Dock.Bottom); root.Children.Add(close);
        var panel = new StackPanel();
        var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = panel };
        root.Children.Add(scroll); Content = root;
        panel.Children.Add(new TextBlock { Text = "Find source passages or browse sampled page openings. These are excerpts of the imported text, not generated answers or legal advice. Verify against the Original view, especially OCR.", TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0,0,0,10) });
        panel.Children.Add(new TextBlock { Text = "Search words or question (up to 300 characters)" });
        AutomationProperties.SetName(_query, "Words or question to locate in this document");
        panel.Children.Add(_query);
        var actions = new WrapPanel(); actions.Children.Add(_find); actions.Children.Add(_overview); panel.Children.Add(actions);
        AutomationProperties.SetLiveSetting(_status, AutomationLiveSetting.Polite);
        panel.Children.Add(_status); panel.Children.Add(_results);
        _query.TextChanged += (_, _) => { _revision++; _results.Children.Clear(); _status.Text = ""; };
        _find.Click += async (_, _) => await Load(false);
        _overview.Click += async (_, _) => await Load(true);
        Closed += (_, _) => _revision++;
        Loaded += (_, _) => _query.Focus();
    }

    private async Task Load(bool overview)
    {
        var revision = ++_revision;
        var query = _query.Text;
        _find.IsEnabled = _overview.IsEnabled = false;
        _results.Children.Clear(); _status.Text = "Finding excerpts locally…";
        try
        {
            var report = await Task.Run(() => overview ? DocumentInsights.Overview(_document, _index) :
                DocumentInsights.Find(_document, _index, query));
            if (revision != _revision || !IsLoaded) return;
            _status.Text = $"{report.Items.Count} excerpts shown. {report.TotalPages} pages; {report.UnreadablePages} without extracted sentences; {report.LowConfidencePages} low-confidence pages. " +
                (overview ? "Sampled page openings, not a complete summary." : "Matched search terms, not a generated answer.");
            if (report.Items.Count == 0) _status.Text += " No excerpts found; try different words or check the original.";
            foreach (var excerpt in report.Items)
            {
                var label = $"Page {excerpt.PageIndex + 1}, paragraph {excerpt.ParagraphIndex + 1}" +
                    (excerpt.LowConfidence ? " — LOW OCR CONFIDENCE" : "") +
                    (excerpt.QueryTerms > 0 ? $" — {excerpt.MatchedTerms} of {excerpt.QueryTerms} terms" : "");
                var header = new TextBlock { Text = label, FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0,12,0,4) };
                _results.Children.Add(header);
                var text = new TextBox { Text = excerpt.Text, IsReadOnly = true, TextWrapping = TextWrapping.Wrap, MaxHeight = 160, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
                AutomationProperties.SetName(text, label + ", excerpt");
                _results.Children.Add(text);
                var jump = new Button { Content = $"Open page {excerpt.PageIndex + 1}, paragraph {excerpt.ParagraphIndex + 1}", HorizontalAlignment = HorizontalAlignment.Left };
                jump.Click += (_, _) => { SelectedGlobalIndex = excerpt.GlobalIndex; DialogResult = true; };
                _results.Children.Add(jump);
            }
        }
        catch (ArgumentException ex) { if (revision == _revision && IsLoaded) _status.Text = ex.Message; }
        finally { if (IsLoaded) _find.IsEnabled = _overview.IsEnabled = true; }
    }
}
