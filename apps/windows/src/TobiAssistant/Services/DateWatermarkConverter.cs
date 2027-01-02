using System.Globalization;
using System.Windows.Data;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// What an empty date field shows. WPF's own placeholder is a long format hint
/// ("Enter a date in the format M/d/yyyy") that cannot fit a 210-px field at the
/// app's 18 pt text size; the field shows "Select a date" instead and the format
/// is available as the field's accessible help text.
/// </summary>
public sealed class DateWatermarkConverter : IValueConverter
{
    public object? Convert(object value, Type targetType, object parameter, CultureInfo culture) =>
        value is string s && s.Length > 0 ? "Select a date" : "Select a date";

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture) => Binding.DoNothing;
}
