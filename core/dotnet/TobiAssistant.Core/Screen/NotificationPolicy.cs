namespace TobiAssistant.Core.Screen;

/// <summary>Why a notification is or is not spoken (P1).</summary>
public enum NotificationVerdict { Announce, OwnApp, NotPublic, UnimportantCategory, Empty, Duplicate }

/// <summary>
/// Notification announcements (P1). Screen readers speak notifications, but not
/// blindly: Tobi never re-announces its own, never reads content the app marked as
/// private/secret (lock-screen visibility below public), ignores service and
/// progress notifications that would produce constant chatter, caps the length and
/// drops an identical notification repeated within a few seconds.
/// </summary>
public static class NotificationPolicy
{
    public const int MaxLength = 200;
    public const long DuplicateWindowMs = 10_000;

    /// <param name="publicOnly">false when the notification's visibility is not public (or unknown).</param>
    /// <param name="isChatter">true for service / progress / status-bar-only notifications.</param>
    public static NotificationVerdict Decide(string? packageName, string? selfPackage, bool publicOnly, bool isChatter, string? title, string? text, Func<bool>? isDuplicate = null)
    {
        if (!string.IsNullOrEmpty(selfPackage) && string.Equals(packageName, selfPackage, StringComparison.OrdinalIgnoreCase)) return NotificationVerdict.OwnApp;
        if (!publicOnly) return NotificationVerdict.NotPublic;
        if (isChatter) return NotificationVerdict.UnimportantCategory;
        if (string.IsNullOrWhiteSpace(title) && string.IsNullOrWhiteSpace(text)) return NotificationVerdict.Empty;
        if (isDuplicate?.Invoke() == true) return NotificationVerdict.Duplicate;
        return NotificationVerdict.Announce;
    }

    /// <summary>One line, bounded, so a long mail body cannot take over the speech queue.</summary>
    public static string Truncate(string? text)
    {
        var t = (text ?? "").Replace('\r', ' ').Replace('\n', ' ').Trim();
        while (t.Contains("  ")) t = t.Replace("  ", " ");
        return t.Length <= MaxLength ? t : t[..MaxLength].TrimEnd() + "…";
    }

    public static string Key(string? title, string? text) => (title ?? "") + "\u001F" + (text ?? "");
}

/// <summary>Drops a notification identical to one announced within <see cref="NotificationPolicy.DuplicateWindowMs"/>.</summary>
public sealed class NotificationDeduper(Func<long>? elapsedMs = null)
{
    private readonly Func<long> _now = elapsedMs ?? (() => System.Diagnostics.Stopwatch.GetTimestamp() * 1000 / System.Diagnostics.Stopwatch.Frequency);
    private readonly Dictionary<string, long> _lastAnnounced = new();
    private long _lastSweep;

    public bool IsDuplicate(string key)
    {
        var now = _now();
        if (now - _lastSweep > 60_000) { foreach (var k in _lastAnnounced.Where(kv => now - kv.Value >= NotificationPolicy.DuplicateWindowMs).Select(kv => kv.Key).ToList()) _lastAnnounced.Remove(k); _lastSweep = now; }
        if (_lastAnnounced.TryGetValue(key, out var at) && now - at < NotificationPolicy.DuplicateWindowMs) return true;
        _lastAnnounced[key] = now;
        return false;
    }

    public void Clear() => _lastAnnounced.Clear();
}
