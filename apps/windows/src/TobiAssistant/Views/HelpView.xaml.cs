using System.Windows.Controls;
using TobiAssistant.Windows.Services;

namespace TobiAssistant.Windows.Views;

/// <summary>
/// In-app Help and Quick Start (TA-001A P1-14): headings, linear reading
/// order and full keyboard access; reads correctly with Narrator, NVDA, JAWS.
/// </summary>
public partial class HelpView : UserControl
{
    private readonly MainWindow _window;

    public HelpView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _window.SetStatus("Help and quick start.", speak: false);
        Focus();
    }

    private void Back_Click(object sender, System.Windows.RoutedEventArgs e) => _window.ShowHome();
}
