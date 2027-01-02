using System.Windows;
using System.Windows.Controls;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Windows UI correction 1. The application's implicit <c>TextBlock</c> style (large font,
/// <c>TextWrapping="Wrap"</c>) is also applied to text blocks INSIDE control templates —
/// a date picker's placeholder, the calendar popup, combo-box items. Setting
/// <c>NoWrapText.Scope="True"</c> on an element gives its whole subtree (including the
/// template parts and the popup it owns) a text style that never wraps: text is trimmed with
/// an ellipsis instead of growing taller than its field.
/// </summary>
public static class NoWrapText
{
    public static readonly DependencyProperty ScopeProperty = DependencyProperty.RegisterAttached(
        "Scope", typeof(bool), typeof(NoWrapText), new PropertyMetadata(false, OnScopeChanged));

    public static bool GetScope(DependencyObject d) => (bool)d.GetValue(ScopeProperty);
    public static void SetScope(DependencyObject d, bool value) => d.SetValue(ScopeProperty, value);

    /// <summary>Font size used inside the scope (the base size is 18 pt, too large for a calendar grid).</summary>
    public static double FontSize { get; set; } = 16;

    private static void OnScopeChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is not FrameworkElement element) return;
        if ((bool)e.NewValue)
        {
            var appStyle = Application.Current?.TryFindResource(typeof(TextBlock)) as Style;
            var style = new Style(typeof(TextBlock), appStyle);
            style.Setters.Add(new Setter(TextBlock.TextWrappingProperty, TextWrapping.NoWrap));
            style.Setters.Add(new Setter(TextBlock.FontSizeProperty, FontSize));
            element.Resources[typeof(TextBlock)] = style;
        }
        else
        {
            element.Resources.Remove(typeof(TextBlock));
        }
    }
}
