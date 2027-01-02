namespace TobiAssistant.Core.Screen;

/// <summary>An open window as announced by the applications list.</summary>
public sealed record AppWindow(string Title, string Application, bool IsDialog = false);

/// <summary>
/// The "open windows / applications" list (P1): a cursor over the windows that
/// are open, so a blind user can hear what is running and choose a window
/// without seeing the taskbar. The adapter supplies the windows and performs
/// the switch; this class only keeps the position and formats the announcement.
/// </summary>
public sealed class WindowList
{
    private IReadOnlyList<AppWindow> _items = Array.Empty<AppWindow>();
    private int _index;

    public IReadOnlyList<AppWindow> Items => _items;
    public int Index => _index;
    public AppWindow? Current => _items.Count == 0 ? null : _items[Math.Clamp(_index, 0, _items.Count - 1)];
    public bool IsOpen { get; private set; }

    public void Open(IEnumerable<AppWindow> windows, string? focusedTitle)
    {
        _items = windows.Where(w => !string.IsNullOrWhiteSpace(w.Title) || w.IsDialog)
                        .OrderBy(w => w.Title, StringComparer.OrdinalIgnoreCase).ToList();
        _index = 0;
        for (var i = 0; i < _items.Count; i++)
            if (string.Equals(_items[i].Title, focusedTitle, StringComparison.OrdinalIgnoreCase)) { _index = i; break; }
        IsOpen = _items.Count > 0;
    }

    public void Close() => IsOpen = false;

    /// <summary>Moves the cursor; returns false (and stays) at the edge.</summary>
    public bool Move(bool forward)
    {
        if (!IsOpen) return false;
        var next = _index + (forward ? 1 : -1);
        if (next < 0 || next >= _items.Count) return false;
        _index = next;
        return true;
    }

    public string Describe()
    {
        var w = Current;
        if (w == null) return "No windows are open.";
        var title = string.IsNullOrWhiteSpace(w.Title) ? "Untitled window" : w.Title.Trim();
        return $"Window {_index + 1} of {_items.Count}: {title}" +
               (string.IsNullOrWhiteSpace(w.Application) ? "" : $", {w.Application.Trim()}") +
               (w.IsDialog ? ", dialog" : "");
    }

    public string DescribeEdge(bool forward) => forward ? "Last window" : "First window";

    /// <summary>The whole list, for "list windows".</summary>
    public string DescribeAll()
    {
        if (_items.Count == 0) return "No windows are open.";
        return $"{_items.Count} window" + (_items.Count == 1 ? "" : "s") + " open: " +
               string.Join(", ", _items.Select(w => string.IsNullOrWhiteSpace(w.Title) ? "Untitled window" : w.Title!.Trim()));
    }
}
