namespace TobiAssistant.Core.Screen;

/// <summary>
/// TA-002 speech interruption, prioritization and event de-duplication.
/// Deterministic and synchronous so it is fully unit-testable: the platform
/// adapter calls <see cref="Enqueue"/>, speaks the returned announcement (if
/// any, interrupting when told), and calls <see cref="Completed"/> when the
/// synthesizer finishes. A double-speech guard collapses repeated events
/// that platforms fire in bursts (focus + name-change + selection on the
/// same control).
/// </summary>
public sealed class SpeechScheduler
{
    private readonly List<Announcement> _queue = new();
    private readonly Dictionary<string, int> _recentKeys = new();
    private Announcement? _current;
    private readonly int _maxQueue;
    private int _clock;

    /// <summary>Length of the de-duplication window in scheduler ticks
    /// (one tick = one <see cref="Enqueue"/> call).</summary>
    public int DedupWindow { get; init; } = 6;

    public SpeechScheduler(int maxQueueLength = 12) => _maxQueue = maxQueueLength;

    public Announcement? Current => _current;
    public int QueuedCount => _queue.Count;

    /// <summary>Enqueue an announcement.</summary>
    /// <list type="bullet">
    /// <item>Critical preempts everything; Focus preempts Normal/Low.</item>
    /// <item>Equal or lower priority queues behind the current utterance.</item>
    /// <item>Low-priority chatter is dropped when the queue is already busy.</item>
    /// <item>Announcements with the same <see cref="Announcement.DedupKey"/>
    /// repeated more than twice inside the window are dropped.</item>
    /// <item>An over-long queue sheds its lowest-priority oldest entry.</item>
    /// </list>
    public SchedulerOutcome Enqueue(Announcement announcement)
    {
        _clock++;
        if (announcement.DedupKey != null)
        {
            var count = _recentKeys.TryGetValue(announcement.DedupKey, out var c) ? c : 0;
            if (count >= 2) return new SchedulerOutcome(SpeechDecision.Dropped, null);
            _recentKeys[announcement.DedupKey] = count + 1;
        }
        if (_clock % DedupWindow == 0) _recentKeys.Clear();

        if (_current == null)
        {
            _current = announcement;
            return new SchedulerOutcome(SpeechDecision.SpeakNow, announcement);
        }
        var preempts = announcement.Priority == SpeechPriority.Critical ||
                       (int)announcement.Priority > (int)_current.Priority;
        if (preempts)
        {
            _current = announcement;
            return new SchedulerOutcome(SpeechDecision.SpeakNow, announcement);
        }
        if (announcement.Priority == SpeechPriority.Low && _queue.Count > 0)
            return new SchedulerOutcome(SpeechDecision.Dropped, null);
        if (_queue.Count >= _maxQueue)
        {
            var oldest = 0;
            for (var i = 1; i < _queue.Count; i++)
                if (_queue[i].Priority < _queue[oldest].Priority) oldest = i;
            _queue.RemoveAt(oldest);
        }
        _queue.Add(announcement);
        return new SchedulerOutcome(SpeechDecision.Queued, null);
    }

    /// <summary>The synthesizer finished the current utterance: hands back
    /// the next announcement to speak (highest priority first, FIFO within a
    /// priority) or null when idle.</summary>
    public Announcement? Completed()
    {
        _current = null;
        if (_queue.Count == 0) return null;
        var best = 0;
        for (var i = 1; i < _queue.Count; i++)
            if (_queue[i].Priority > _queue[best].Priority) best = i;
        _current = _queue[best];
        _queue.RemoveAt(best);
        return _current;
    }

    /// <summary>Emergency mute: everything is discarded, nothing is current.</summary>
    public void Clear()
    {
        _queue.Clear();
        _current = null;
        _recentKeys.Clear();
    }
}
