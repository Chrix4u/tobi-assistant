namespace TobiAssistant.Core.Screen;

/// <summary>Kinds of element the virtual navigator can jump between.</summary>
public enum NavigationTarget : byte
{
    Heading, Link, EditableControl, FormControl, Table, Landmark, ListItem, Image, ListItemOrHeading
}

/// <summary>Result of a virtual-navigation jump.</summary>
public sealed record NavigationResult(int Index, AccessibilityNode Node, bool Wrapped);

/// <summary>
/// TA-002 screen-reader virtual navigation: builds ordered element lists from
/// an accessibility snapshot and answers next/previous/list requests. Pure
/// and platform-neutral; the Windows adapter walks UIA, the Android service
/// walks AccessibilityNodeInfo trees, both into the same snapshot type.
/// </summary>
public static class VirtualNavigator
{
    /// <summary>All nodes of a kind in document order.</summary>
    public static IReadOnlyList<AccessibilityNode> Collect(AccessibilityNode root, NavigationTarget target)
    {
        return root.DescendantsAndSelf().Where(n => Matches(n, target)).ToList();
    }

    public static bool Matches(AccessibilityNode node, NavigationTarget target) => target switch
    {
        NavigationTarget.Heading => node.Role == AccessibilityRole.Heading,
        NavigationTarget.Link => node.Role == AccessibilityRole.Link,
        NavigationTarget.EditableControl => node.Role == AccessibilityRole.EditableText,
        NavigationTarget.FormControl => node.Role is AccessibilityRole.Button or AccessibilityRole.CheckBox
            or AccessibilityRole.RadioButton or AccessibilityRole.ComboBox or AccessibilityRole.Slider
            or AccessibilityRole.ToggleButton or AccessibilityRole.Switch,
        NavigationTarget.Table => node.Role == AccessibilityRole.Table,
        NavigationTarget.Landmark => node.Role == AccessibilityRole.Landmark,
        NavigationTarget.ListItem => node.Role == AccessibilityRole.ListItem,
        NavigationTarget.Image => node.Role == AccessibilityRole.Image,
        NavigationTarget.ListItemOrHeading => node.Role is AccessibilityRole.ListItem or AccessibilityRole.Heading,
        _ => false
    };

    /// <summary>Index of the first node in <paramref name="items"/> at or after
    /// <paramref name="currentId"/>, or -1.</summary>
    public static int IndexOf(IReadOnlyList<AccessibilityNode> items, string? currentId)
    {
        for (var i = 0; i < items.Count; i++)
            if (items[i].Id == currentId) return i;
        return -1;
    }

    /// <summary>Next element of a kind relative to the current node id;
    /// wraps around the document unless <paramref name="wrap"/> is false.</summary>
    public static NavigationResult? Next(IReadOnlyList<AccessibilityNode> items, string? currentId, bool wrap = true)
    {
        if (items.Count == 0) return null;
        var current = IndexOf(items, currentId);
        var next = current < 0 ? 0 : current + 1;
        if (next >= items.Count)
        {
            if (!wrap) return null;
            return new NavigationResult(0, items[0], Wrapped: true);
        }
        return new NavigationResult(next, items[next], Wrapped: false);
    }

    public static NavigationResult? Previous(IReadOnlyList<AccessibilityNode> items, string? currentId, bool wrap = true)
    {
        if (items.Count == 0) return null;
        var current = IndexOf(items, currentId);
        var previous = current < 0 ? items.Count - 1 : current - 1;
        if (previous < 0)
        {
            if (!wrap) return null;
            return new NavigationResult(items.Count - 1, items[^1], Wrapped: true);
        }
        return new NavigationResult(previous, items[previous], Wrapped: false);
    }

    /// <summary>"Headings list. 1 heading level 1 Inbox. 2 heading level 2 …"
    /// — the searchable element overview a blind user hears before jumping.</summary>
    public static string DescribeList(string label, IReadOnlyList<AccessibilityNode> items, PunctuationMode punctuation)
    {
        if (items.Count == 0) return $"No {label}";
        var sb = new System.Text.StringBuilder($"{items.Count} {label}");
        for (var i = 0; i < items.Count && i < 50; i++)
        {
            sb.Append(". ").Append(i + 1).Append(' ');
            sb.Append(ScreenReaderFormatter.DescribeFocus(items[i], Verbosity.Medium, punctuation));
        }
        return sb.ToString();
    }

    /// <summary>
    /// TA-002 continuous reading ("say all"): every speakable element in
    /// document order. Empty-named structural containers are skipped; the
    /// order is the reading order on both platforms.
    /// </summary>
    public static IReadOnlyList<AccessibilityNode> ReadingSequence(AccessibilityNode root)
    {
        return root.DescendantsAndSelf()
            .Where(n => n.Role != AccessibilityRole.Window && n.Role != AccessibilityRole.Dialog)
            .Where(n => !string.IsNullOrWhiteSpace(n.Name) ||
                        (n.Role == AccessibilityRole.EditableText && !string.IsNullOrEmpty(n.Value)))
            .ToList();
    }

    /// <summary>Flattens a reading sequence into one spoken text for the
    /// "read window" command.</summary>
    public static string ReadAll(AccessibilityNode root, PunctuationMode punctuation, int maxCharacters = 4000)
    {
        var sb = new System.Text.StringBuilder();
        foreach (var node in ReadingSequence(root))
        {
            var line = ScreenReaderFormatter.DescribeFocus(node, Verbosity.Medium, punctuation);
            if (line.Length == 0) continue;
            if (sb.Length + line.Length + 2 > maxCharacters)
            {
                sb.Append(" …more content follows.");
                break;
            }
            sb.Append(line).Append(". ");
        }
        return sb.ToString().Trim();
    }
}
