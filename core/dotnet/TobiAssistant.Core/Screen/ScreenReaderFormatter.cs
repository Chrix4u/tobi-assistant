using System.Text;

namespace TobiAssistant.Core.Screen;

/// <summary>
/// TA-002 focused-control reading, caret/selection announcements, keyboard
/// echo, punctuation and verbosity. Pure functions over
/// <see cref="AccessibilityNode"/> — no platform types. The same rules run on
/// Windows and Android.
/// </summary>
public static class ScreenReaderFormatter
{
    private static readonly Dictionary<AccessibilityRole, string> RoleNames = new()
    {
        [AccessibilityRole.Window] = "window", [AccessibilityRole.Dialog] = "dialog",
        [AccessibilityRole.Button] = "button", [AccessibilityRole.CheckBox] = "check box",
        [AccessibilityRole.RadioButton] = "radio button", [AccessibilityRole.ToggleButton] = "toggle button",
        [AccessibilityRole.ComboBox] = "combo box", [AccessibilityRole.EditableText] = "edit",
        [AccessibilityRole.StaticText] = "text", [AccessibilityRole.Heading] = "heading",
        [AccessibilityRole.Link] = "link", [AccessibilityRole.Image] = "image",
        [AccessibilityRole.List] = "list", [AccessibilityRole.ListItem] = "item",
        [AccessibilityRole.MenuItem] = "menu item", [AccessibilityRole.MenuBar] = "menu bar",
        [AccessibilityRole.Tab] = "tab", [AccessibilityRole.TabList] = "tab list",
        [AccessibilityRole.Table] = "table", [AccessibilityRole.TableCell] = "cell",
        [AccessibilityRole.TableRow] = "row", [AccessibilityRole.Slider] = "slider",
        [AccessibilityRole.Switch] = "switch", [AccessibilityRole.ProgressBar] = "progress bar",
        [AccessibilityRole.StatusBar] = "status bar", [AccessibilityRole.ToolBar] = "tool bar",
        [AccessibilityRole.TreeItem] = "tree item", [AccessibilityRole.Landmark] = "landmark",
        [AccessibilityRole.Notification] = "notification", [AccessibilityRole.Pane] = "pane",
        [AccessibilityRole.Grouping] = "group"
    };

    private static readonly Dictionary<char, string> SymbolNames = new()
    {
        ['.'] = "dot", [','] = "comma", ['?'] = "question mark", ['!'] = "exclamation mark",
        [':'] = "colon", [';'] = "semicolon", ['-'] = "dash", ['_'] = "underscore",
        ['/'] = "slash", ['\\'] = "backslash", ['('] = "left paren", [')'] = "right paren",
        ['['] = "left bracket", [']'] = "right bracket", ['{'] = "left brace", ['}'] = "right brace",
        ['"'] = "quote", ['\''] = "apostrophe", ['@'] = "at", ['#'] = "hash", ['%'] = "percent",
        ['&'] = "and", ['*'] = "star", ['+'] = "plus", ['='] = "equals", ['<'] = "less than",
        ['>'] = "greater than", ['|'] = "bar", ['~'] = "tilde", ['^'] = "caret", ['$'] = "dollar"
    };

    /// <summary>Symbols spoken in <see cref="PunctuationMode.Some"/> (sentence punctuation).</summary>
    private static readonly HashSet<char> SentencePunctuation = new() { '.', ',', '?', '!', ':', ';' };

    public static string RoleName(AccessibilityRole role) =>
        RoleNames.TryGetValue(role, out var name) ? name : "item";

    public static string DescribeWindow(string? title, bool isDialog)
    {
        var kind = isDialog ? "dialog" : "window";
        return string.IsNullOrWhiteSpace(title) ? kind : $"{kind}, {title.Trim()}";
    }

    public static string DescribeNotification(string? title, string? text)
    {
        var sb = new StringBuilder("notification");
        if (!string.IsNullOrWhiteSpace(title)) sb.Append(", ").Append(title.Trim());
        if (!string.IsNullOrWhiteSpace(text)) sb.Append(". ").Append(text.Trim());
        return sb.ToString();
    }

    /// <summary>TA-002 mouse-pointer announcement of the node under the pointer.</summary>
    public static string DescribePointedAt(AccessibilityNode node) =>
        node.Role == AccessibilityRole.Unknown ? string.Empty : DescribeFocus(node, Verbosity.Short, PunctuationMode.Some);

    /// <summary>
    /// TA-002 focused-control reading. PROTECTED FIELDS: a password node is
    /// announced as "password edit" plus its label — its value is never read,
    /// whatever the verbosity.
    /// </summary>
    public static string DescribeFocus(AccessibilityNode node, Verbosity verbosity, PunctuationMode punctuation)
    {
        var parts = new List<string>();

        if (node.IsPassword)
        {
            // TA-MASTER-004 P0-4: also reached for an element whose password status could not be
            // established (fail closed) — it is announced as protected, never read.
            parts.Add(node.Role == AccessibilityRole.Unknown ? "protected element" : "password edit");
            if (!string.IsNullOrWhiteSpace(node.Name)) parts.Add(node.Name!.Trim());
            if (!node.IsEnabled) parts.Add("dimmed");
            return string.Join(", ", parts);
        }

        if (node.Role == AccessibilityRole.Heading && node.HeadingLevel is > 0)
            parts.Add($"heading level {node.HeadingLevel}");
        else
            parts.Add(RoleName(node.Role));

        if (!string.IsNullOrWhiteSpace(node.Name))
            parts.Add(ApplyPunctuation(node.Name!.Trim(), punctuation));

        if (verbosity != Verbosity.Short)
        {
            if (node.IsChecked.HasValue && node.Role is AccessibilityRole.CheckBox or AccessibilityRole.RadioButton or AccessibilityRole.ToggleButton or AccessibilityRole.Switch)
                parts.Add(node.IsChecked.Value ? "checked" : "not checked");
            if (node.IsSelected) parts.Add("selected");
            if (node.ItemIndex is >= 0 && node.ItemCount is > 0)
                parts.Add($"{node.ItemIndex + 1} of {node.ItemCount}");
        }

        if (verbosity == Verbosity.Long)
        {
            if (node.Role == AccessibilityRole.EditableText && node.Value != null)
                parts.Add(node.Value.Length == 0 ? "blank" : ApplyPunctuation(node.Value, punctuation));
            if (node.Role == AccessibilityRole.Slider && node.Value != null) parts.Add(node.Value);
            if (!string.IsNullOrWhiteSpace(node.Description)) parts.Add(node.Description!.Trim());
        }

        if (!node.IsEnabled) parts.Add("dimmed");
        if (verbosity == Verbosity.Long && !string.IsNullOrWhiteSpace(node.Shortcut))
            parts.Add($"shortcut {node.Shortcut}");
        return string.Join(", ", parts);
    }

    /// <summary>Editable text: the line holding the caret ("line …", or
    /// "blank line"), with punctuation per settings.</summary>
    public static string DescribeCaretLine(string? text, int caretOffset, PunctuationMode punctuation)
    {
        if (string.IsNullOrEmpty(text)) return "blank";
        var offset = Math.Clamp(caretOffset, 0, text.Length);
        var lineStart = text.LastIndexOf('\n', Math.Max(0, offset - 1));
        lineStart = lineStart < 0 ? 0 : lineStart + 1;
        var lineEnd = text.IndexOf('\n', offset);
        if (lineEnd < 0) lineEnd = text.Length;
        var line = text[lineStart..lineEnd];
        if (line.Length > 300) line = line[..300] + "…";
        return line.Trim().Length == 0 ? "blank line" : $"line {ApplyPunctuation(line, punctuation)}";
    }

    /// <summary>Editable text: "selected …" or "selection cleared".</summary>
    public static string DescribeSelection(string? text, int start, int end, PunctuationMode punctuation)
    {
        if (string.IsNullOrEmpty(text) || end <= start) return "selection cleared";
        start = Math.Clamp(start, 0, text.Length);
        end = Math.Clamp(end, 0, text.Length);
        var selected = text[start..end];
        if (selected.Length > 200) selected = selected[..200] + "…";
        return $"selected {ApplyPunctuation(selected.Replace('\n', ' '), punctuation)}";
    }

    /// <summary>TA-002 configurable punctuation: None keeps symbols silent,
    /// Some (default) speaks sentence punctuation, All speaks every known
    /// symbol. Letters, digits and whitespace are never altered.</summary>
    public static string ApplyPunctuation(string text, PunctuationMode mode)
    {
        if (string.IsNullOrEmpty(text) || mode == PunctuationMode.None) return text;
        var sb = new StringBuilder(text.Length + 16);
        foreach (var c in text)
        {
            if (SymbolNames.TryGetValue(c, out var name) &&
                (mode == PunctuationMode.All || SentencePunctuation.Contains(c)))
            {
                AppendSpaced(sb, name);
            }
            else
            {
                sb.Append(c);
            }
        }
        // a spoken symbol is followed by its own space: collapse the runs
        // that result from the original spacing ("Hello comma  world")
        var result = sb.ToString();
        var collapsed = new StringBuilder(result.Length);
        var lastWasSpace = false;
        foreach (var c in result)
        {
            if (c == ' ')
            {
                if (lastWasSpace) continue;
                lastWasSpace = true;
            }
            else
            {
                lastWasSpace = false;
            }
            collapsed.Append(c);
        }
        return collapsed.ToString().Trim();
    }

    private static void AppendSpaced(StringBuilder sb, string word)
    {
        if (sb.Length > 0 && !char.IsWhiteSpace(sb[^1])) sb.Append(' ');
        sb.Append(word).Append(' ');
    }

    /// <summary>
    /// TA-002 character echo — TRANSIENT accessibility feedback. The caller
    /// passes the character just typed and the focused node; the result is
    /// spoken immediately and never stored, logged or batched. Returns null
    /// when nothing should be spoken (echo off, password field, controls).
    /// </summary>
    public static string? EchoCharacter(char c, AccessibilityNode focused, EchoMode mode)
    {
        if (mode == EchoMode.Off) return null;
        if (focused.IsPassword) return null; // protected — whatever the role (fail closed)
        if (char.IsControl(c) && c != '\n' && c != '\r' && c != '\t') return null;
        return c switch
        {
            ' ' => "space",
            '\n' or '\r' => "new line",
            '\t' => "tab",
            '\b' => "backspace",
            _ when SymbolNames.TryGetValue(c, out var name) => name,
            _ => c.ToString()
        };
    }

    /// <summary>
    /// TA-002 word echo: the caller accumulates the current word in memory
    /// ONLY while it is being typed (never persisted) and passes it when a
    /// word boundary is reached. Returns null when the word should not be
    /// spoken (empty, whitespace-only, or inside a protected field).
    /// </summary>
    public static string? EchoWord(string? currentWord, AccessibilityNode focused, EchoMode mode)
    {
        if (mode is EchoMode.Off or EchoMode.Characters) return null;
        if (focused.IsPassword) return null; // protected — whatever the role (fail closed)
        if (string.IsNullOrWhiteSpace(currentWord)) return null;
        return currentWord.Trim();
    }
}
