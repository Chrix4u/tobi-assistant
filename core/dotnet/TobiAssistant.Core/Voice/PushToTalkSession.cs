namespace TobiAssistant.Core.Voice;

public enum PushToTalkState { Idle, Listening, Finalizing }

/// <summary>Why a push-to-talk session ended.</summary>
public enum PushToTalkReason
{
    FinalResult,      // the recogniser delivered a final transcript
    PartialResult,    // released; no final arrived in time — the last partial transcript is used
    NothingHeard,     // released; nothing was recognised
    RecogniserError,
    CaptureTimeout,   // held longer than the maximum capture time
    Cancelled,        // cancelled by the user, lifecycle or a new session
}

/// <summary>Exactly one outcome per session. Carries the session id so an adapter can tell it from a stale callback.</summary>
public sealed record PushToTalkOutcome(int SessionId, string? Transcript, PushToTalkReason Reason, bool IsFinalTranscript);

/// <summary>
/// Push-to-talk session logic (TA-MASTER-004 P0-1), shared by every platform:
/// the microphone is open only between <see cref="Begin"/> and the outcome.
/// Releasing the button ends capture and starts a short finalising window in
/// which a final transcript may still arrive; after that the last partial
/// transcript is used, or "nothing heard" is reported. Every callback carries
/// the session id it belongs to, so a late callback from a cancelled or
/// superseded session is ignored instead of being mistaken for current speech.
/// Held sessions time out, so a button that is never released (or a stuck key)
/// cannot leave the microphone open.
/// Thread-safe: the release comes from the UI thread, recogniser callbacks from
/// the recogniser's own threads and the time limit from a timer, and a session
/// is completed exactly once whichever of them gets there first.
/// </summary>
public sealed class PushToTalkSession
{
    public const int DefaultFinalizeTimeoutMs = 2500;
    public const int DefaultMaxCaptureMs = 30_000;
    public const int TickIntervalMs = 250;

    private readonly object _gate = new();
    private readonly Func<long> _elapsedMs;
    private readonly int _finalizeTimeoutMs;
    private readonly int _maxCaptureMs;

    private int _nextSessionId = 1;
    private int? _activeSession;
    private long _beganAtMs;
    private long _releaseAtMs;
    private string? _lastFinal;
    private string? _lastPartial;
    private bool _heardAnything;

    public PushToTalkSession(Func<long>? elapsedMs = null, int finalizeTimeoutMs = DefaultFinalizeTimeoutMs, int maxCaptureMs = DefaultMaxCaptureMs)
    {
        _elapsedMs = elapsedMs ?? (() => System.Diagnostics.Stopwatch.GetTimestamp() * 1000 / System.Diagnostics.Stopwatch.Frequency);
        _finalizeTimeoutMs = finalizeTimeoutMs;
        _maxCaptureMs = maxCaptureMs;
    }

    public PushToTalkState State { get { lock (_gate) return _state; } }
    private PushToTalkState _state = PushToTalkState.Idle;
    public int? ActiveSessionId { get { lock (_gate) return _activeSession; } }
    public bool IsMicrophoneOpen => State == PushToTalkState.Listening;

    /// <summary>Raised exactly once per session with the transcript to submit (or null when nothing was heard).
    /// Raised outside the session lock, on whichever thread completed the session.</summary>
    public event Action<PushToTalkOutcome>? Completed;

    /// <summary>Starts a session. A session already in progress is cancelled first.</summary>
    public int Begin()
    {
        PushToTalkOutcome? superseded = null;
        int id;
        lock (_gate)
        {
            if (_activeSession is { } previous) superseded = new PushToTalkOutcome(previous, null, PushToTalkReason.Cancelled, false);
            id = _nextSessionId++;
            _activeSession = id;
            _lastFinal = null;
            _lastPartial = null;
            _heardAnything = false;
            _beganAtMs = _elapsedMs();
            _releaseAtMs = 0;
            _state = PushToTalkState.Listening;
        }
        if (superseded != null) Completed?.Invoke(superseded);
        return id;
    }

    /// <summary>The button was released: capture must stop now. Ends immediately when a final transcript already exists.</summary>
    public void Release()
    {
        PushToTalkOutcome? outcome = null;
        lock (_gate)
        {
            if (_state != PushToTalkState.Listening || _activeSession == null) return;
            _releaseAtMs = _elapsedMs();
            if (_lastFinal != null)
                outcome = FinishLocked(new PushToTalkOutcome(_activeSession.Value, _lastFinal, PushToTalkReason.FinalResult, true));
            else
                _state = PushToTalkState.Finalizing;
        }
        if (outcome != null) Completed?.Invoke(outcome);
    }

    public void OnPartial(int sessionId, string? text)
    {
        lock (_gate)
        {
            if (_activeSession != sessionId || _state == PushToTalkState.Idle) return;
            if (string.IsNullOrWhiteSpace(text)) return;
            _lastPartial = text.Trim();
            _heardAnything = true;
        }
    }

    /// <summary>A final transcript. During capture the latest final replaces earlier ones; after release it completes the session.</summary>
    public void OnFinal(int sessionId, string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) { OnError(sessionId); return; }
        PushToTalkOutcome? outcome = null;
        lock (_gate)
        {
            if (_activeSession != sessionId || _state == PushToTalkState.Idle) return;
            _lastFinal = text.Trim();
            _heardAnything = true;
            if (_state == PushToTalkState.Finalizing)
                outcome = FinishLocked(new PushToTalkOutcome(sessionId, _lastFinal, PushToTalkReason.FinalResult, true));
        }
        if (outcome != null) Completed?.Invoke(outcome);
    }

    /// <summary>The recogniser stopped (error, or cancelled by release). Anything heard so far is kept.</summary>
    public void OnError(int sessionId)
    {
        PushToTalkOutcome? outcome = null;
        lock (_gate)
        {
            if (_activeSession != sessionId || _state == PushToTalkState.Idle) return;
            outcome = FinishLocked(HeardLocked(sessionId));
        }
        if (outcome != null) Completed?.Invoke(outcome);
    }

    /// <summary>User cancel, lifecycle pause, or disposal. Any callback for the cancelled session becomes stale.</summary>
    public void Cancel()
    {
        PushToTalkOutcome? outcome = null;
        lock (_gate)
        {
            if (_activeSession is { } id) outcome = FinishLocked(new PushToTalkOutcome(id, null, PushToTalkReason.Cancelled, false));
        }
        if (outcome != null) Completed?.Invoke(outcome);
    }

    /// <summary>Call periodically (every <see cref="TickIntervalMs"/>). Enforces the capture and finalising time limits.</summary>
    public void Tick()
    {
        PushToTalkOutcome? outcome = null;
        lock (_gate)
        {
            if (_activeSession == null) return;
            var now = _elapsedMs();
            if (_state == PushToTalkState.Listening && now - _beganAtMs >= _maxCaptureMs)
                outcome = FinishLocked(new PushToTalkOutcome(_activeSession.Value, _heardAnything ? (_lastFinal ?? _lastPartial) : null, PushToTalkReason.CaptureTimeout, _lastFinal != null));
            else if (_state == PushToTalkState.Finalizing && now - _releaseAtMs >= _finalizeTimeoutMs)
                outcome = FinishLocked(HeardLocked(_activeSession.Value));
        }
        if (outcome != null) Completed?.Invoke(outcome);
    }

    /// <summary>True when the callback belongs to the session that is open right now.</summary>
    public bool IsCurrent(int sessionId) { lock (_gate) return _activeSession == sessionId; }

    private PushToTalkOutcome HeardLocked(int sessionId) => _heardAnything
        ? new PushToTalkOutcome(sessionId, _lastPartial, PushToTalkReason.PartialResult, false)
        : new PushToTalkOutcome(sessionId, null, PushToTalkReason.NothingHeard, false);

    private PushToTalkOutcome FinishLocked(PushToTalkOutcome outcome)
    {
        _activeSession = null;
        _state = PushToTalkState.Idle;
        _lastFinal = null;
        _lastPartial = null;
        return outcome;
    }
}

/// <summary>A monotonic clock in milliseconds. Injectable so time-based rules can be tested.</summary>
public interface IMonotonicClock
{
    long ElapsedMs { get; }
}

public sealed class MonotonicClock : IMonotonicClock
{
    public long ElapsedMs => System.Diagnostics.Stopwatch.GetTimestamp() * 1000 / System.Diagnostics.Stopwatch.Frequency;
}
