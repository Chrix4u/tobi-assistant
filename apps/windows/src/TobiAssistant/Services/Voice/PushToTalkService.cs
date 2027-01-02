using System.Globalization;
using System.Speech.Recognition;
using System.Threading;
using TobiAssistant.Core.Voice;

namespace TobiAssistant.Windows.Services.Voice;

/// <summary>
/// Tobi Voice on Windows: push-to-talk through the installed Windows recogniser
/// (TA-MASTER-004 P0-1). The microphone is open only while the talk button or F9
/// is held: releasing it calls <see cref="SpeechRecognitionEngine.RecognizeAsyncCancel"/>
/// at once and releases the audio input as soon as the recogniser confirms the
/// stop, then a short finalising window (2.5 s) allows a final transcript that was
/// already on its way. A session that is never released times out after 30 s and
/// closes the microphone itself. Closing the window or leaving the reader
/// cancels any open session. Every recogniser callback is attributed to the
/// session whose capture produced it, so a late callback from an earlier
/// session can never be mistaken for current speech, and two captures never
/// overlap. Before listening, Tobi's own speech is paused and announcements
/// stopped, so a document being read aloud cannot be heard back as a command.
/// Nothing leaves the computer.
/// </summary>
public sealed class PushToTalkService : IDisposable
{
    private readonly SpeakerService _speaker;
    private readonly TobiVoiceEngine _engine = new();
    private readonly PushToTalkSession _session = new();
    private readonly Timer _ticker;
    private readonly object _captureGate = new();
    private SpeechRecognitionEngine? _recognizer;

    private int _captureSessionId;       // the session whose audio the recogniser is capturing
    private bool _captureOpen;
    private bool _restartPending;        // a newer session is waiting for the previous capture to finish closing
    private int _restartSessionId;
    private bool _resumeReadingAfter;    // Tobi paused its own reading for this session and must resume it
    private VoiceContext _context = VoiceContext.None;

    public PushToTalkService(SpeakerService speaker)
    {
        _speaker = speaker;
        _session.Completed += OnSessionCompleted;
        _ticker = new Timer(_ => SafeTick(), null, PushToTalkSession.TickIntervalMs, PushToTalkSession.TickIntervalMs);
        try
        {
            _recognizer = new SpeechRecognitionEngine(CultureInfo.CurrentUICulture);
            _recognizer.LoadGrammar(new DictationGrammar());
            _recognizer.SpeechHypothesized += OnHypothesized;   // interim results while the button is held
            _recognizer.SpeechRecognized += OnSpeechRecognized;
            _recognizer.RecognizeCompleted += OnRecognizeCompleted;
            EngineInfo = $"{_recognizer.RecognizerInfo?.Name} ({_recognizer.RecognizerInfo?.Culture})";
        }
        catch (Exception ex)
        {
            // No recogniser for this culture, or no dictation engine installed.
            UnavailableReason = "Speech recognition is not available on this computer: " + ex.Message;
            try { _recognizer?.Dispose(); } catch { }
            _recognizer = null;
        }
    }

    public bool IsAvailable => _recognizer != null;
    /// <summary>True while the microphone is open (the button is held).</summary>
    public bool IsListening => _session.IsMicrophoneOpen;
    /// <summary>True while a released session is still waiting for its final transcript.</summary>
    public bool IsFinalizing => _session.State == PushToTalkState.Finalizing;
    public string? EngineInfo { get; }
    public string? UnavailableReason { get; }
    public TobiVoiceEngine Engine => _engine;

    /// <summary>A transcript was understood (or rejected) and Tobi decided what to do. Raised on the UI thread.</summary>
    public event Action<VoiceIntent>? IntentReceived;
    /// <summary>Short progress text for the status bar (listening, heard, nothing heard…). Raised on the UI thread.</summary>
    public event Action<string>? Status;

    /// <summary>Starts one utterance. Tobi's own speech is silenced first so it cannot be heard back as a command.</summary>
    public void StartListening(VoiceContext context)
    {
        _context = context;
        if (_recognizer == null) { RaiseStatus(UnavailableReason ?? "Speech recognition is not available."); return; }
        if (_session.IsMicrophoneOpen) return;
        if (_session.State != PushToTalkState.Idle) _session.Cancel();   // a new press supersedes a session still finalising
        _resumeReadingAfter = _speaker.IsReading && !_speaker.IsPaused();  // resume afterwards unless the user had paused
        _speaker.StopAnnouncements();
        _speaker.Pause();
        var id = _session.Begin();
        RaiseStatus("Listening. Speak, then release the button.");
        bool deferred;
        lock (_captureGate)
        {
            deferred = _captureOpen;                   // previous capture still closing: start ours the moment it is closed
            if (deferred) { _restartPending = true; _restartSessionId = id; }
        }
        if (!deferred) BeginCapture(id);
    }

    /// <summary>The button was released: capture ends now. A final transcript may still arrive during the finalising window.</summary>
    public void StopListening()
    {
        if (!_session.IsMicrophoneOpen) return;
        _session.Release();          // completes immediately when a final transcript was already heard
        CloseCapture(force: false);   // ends the recognition operation; the audio input is released on completion
    }

    /// <summary>User cancel, window closing, reader closed, or disposal.</summary>
    public void CancelListening()
    {
        _session.Cancel();
        CloseCapture(force: false);
    }

    /// <summary>The document that is open right now. A pending destructive confirmation bound to another document is dropped.</summary>
    public void SetContext(VoiceContext context)
    {
        _context = context;
        if (_engine.InvalidateConfirmation(context))
            RaiseStatus("The open document changed, so the pending confirmation was cancelled.");
    }

    private void BeginCapture(int sessionId)
    {
        try
        {
            lock (_captureGate) { _captureSessionId = sessionId; _captureOpen = true; }
            _recognizer!.SetInputToDefaultAudioDevice();
            _recognizer.RecognizeAsync(RecognizeMode.Multiple);   // stays open until the session releases it
        }
        catch (Exception ex)
        {
            lock (_captureGate) { _captureOpen = false; }
            _session.Cancel();
            ResumeReading();
            RaiseStatus("Could not start the microphone: " + ex.Message);
        }
    }

    private void CloseCapture(bool force)
    {
        bool open;
        int sessionId;
        lock (_captureGate) { open = _captureOpen; sessionId = _captureSessionId; if (force && open) _captureOpen = false; }
        if (!open) return;
        try { _recognizer?.RecognizeAsyncCancel(); } catch { }
        if (force)
        {
            // The recogniser did not confirm the stop (a session that timed out): release the audio input directly.
            try { _recognizer?.SetInputToNull(); } catch { }
            System.Diagnostics.Debug.WriteLine($"Push-to-talk: capture for session {sessionId} force-closed.");
        }
    }

    private void OnRecognizeCompleted(object? sender, RecognizeCompletedEventArgs e)
    {
        int restartId = 0, sessionId;
        bool restart;
        lock (_captureGate)
        {
            if (!_captureOpen) return;                 // a completion for a capture already treated as closed
            _captureOpen = false;
            sessionId = _captureSessionId;
            restart = _restartPending; _restartPending = false;
            restartId = _restartSessionId;
        }
        try { _recognizer?.SetInputToNull(); } catch { }   // the microphone is released here
        if (restart) { BeginCapture(restartId); return; }
        if (e.Error != null) { _session.OnError(sessionId); return; }
        if (!e.Cancelled) _session.OnError(sessionId);     // ended without a cancel: treat as a recogniser stop
        // e.Cancelled: the release (or a cancel) ended it; the session is finalising on its own timer.
    }

    private void SafeTick()
    {
        try { _session.Tick(); }
        catch (Exception ex) { System.Diagnostics.Debug.WriteLine("Push-to-talk tick failed: " + ex.Message); }
    }

    private void OnSessionCompleted(PushToTalkOutcome outcome)
    {
        RunOnUi(() =>
        {
            ResumeReading();
            if (outcome.Reason == PushToTalkReason.CaptureTimeout) CloseCapture(force: true);
            if (outcome.Reason == PushToTalkReason.Cancelled) { RaiseStatus("Cancelled."); return; }
            if (outcome.Transcript == null)
            {
                RaiseStatus(outcome.Reason switch
                {
                    PushToTalkReason.CaptureTimeout => "Nothing was heard before the 30 second limit. Hold the button, speak, then release.",
                    PushToTalkReason.RecogniserError => "Speech recognition stopped with an error.",
                    PushToTalkReason.PartialResult => "Nothing was heard.",
                    _ => "Nothing was heard."
                });
                return;
            }
            RaiseStatus(outcome.Reason == PushToTalkReason.CaptureTimeout
                ? "The 30 second limit was reached; using what was heard: " + outcome.Transcript
                : "Heard: " + outcome.Transcript);
            Submit(outcome.Transcript);
        });
    }

    private void Submit(string transcript)
    {
        var intent = _engine.Submit(transcript, VoiceSource.Microphone, _context);
        if (!string.IsNullOrEmpty(intent.SpokenReply)) _speaker.SpeakAnnouncement(intent.SpokenReply, interrupt: true);
        IntentReceived?.Invoke(intent);
    }

    /// <summary>Feeds a transcript from a test path; always the microphone source.</summary>
    public void SubmitTranscriptForTesting(string text) => RunOnUi(() => Submit(text));

    private void ResumeReading()
    {
        if (!_resumeReadingAfter) return;
        _resumeReadingAfter = false;
        _speaker.Resume();
    }

    private void RaiseStatus(string message) => RunOnUi(() => Status?.Invoke(message));

    /// <summary>Session outcomes can arrive from the recogniser's thread or the timer; the app's events are raised on the UI thread.</summary>
    private static void RunOnUi(Action action)
    {
        var dispatcher = System.Windows.Application.Current?.Dispatcher;
        if (dispatcher == null || dispatcher.CheckAccess()) { action(); return; }
        if (dispatcher.HasShutdownStarted || dispatcher.HasShutdownFinished) return;   // the window is closing
        dispatcher.BeginInvoke(action);
    }

    private void OnSpeechRecognized(object? sender, SpeechRecognizedEventArgs e)
    {
        int sessionId; lock (_captureGate) sessionId = _captureSessionId;
        _session.OnFinal(sessionId, e.Result?.Text);
    }

    private void OnHypothesized(object? sender, SpeechHypothesizedEventArgs e)
    {
        int sessionId; lock (_captureGate) sessionId = _captureSessionId;
        _session.OnPartial(sessionId, e.Result?.Text);
    }

    public void Dispose()
    {
        _session.Cancel();
        CloseCapture(force: true);
        _ticker.Dispose();
        try { _recognizer?.SetInputToNull(); } catch { }
        try { _recognizer?.Dispose(); } catch { }
        _recognizer = null;
    }
}
