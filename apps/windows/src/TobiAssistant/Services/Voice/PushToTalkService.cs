using System.Globalization;
using System.Speech.Recognition;
using TobiAssistant.Core.Voice;

namespace TobiAssistant.Windows.Services.Voice;

/// <summary>
/// TA-006 Tobi Voice on Windows: push-to-talk speech recognition through the
/// installed Windows recogniser (System.Speech). Tobi listens ONLY while the
/// user holds the talk button or F9. Before listening, Tobi's own speech is
/// paused and announcements are stopped, so a document Tobi is reading aloud
/// can never be heard back as a command. Transcripts go to the shared
/// <see cref="TobiVoiceEngine"/>, which decides what (if anything) runs.
/// Nothing leaves the computer.
/// </summary>
public sealed class PushToTalkService : IDisposable
{
    private readonly SpeakerService _speaker;
    private readonly TobiVoiceEngine _engine = new();
    private SpeechRecognitionEngine? _recognizer;
    private int _tick;
    private bool _resumeReadingAfter;

    public PushToTalkService(SpeakerService speaker)
    {
        _speaker = speaker;
        try
        {
            _recognizer = new SpeechRecognitionEngine(CultureInfo.CurrentUICulture);
            _recognizer.SetInputToDefaultAudioDevice();
            _recognizer.LoadGrammar(new DictationGrammar());
            _recognizer.RecognizeCompleted += OnRecognizeCompleted;
            _recognizer.SpeechDetected += (_, _) => Status?.Invoke("Listening…");
            EngineInfo = $"{_recognizer.RecognizerInfo?.Name} ({_recognizer.RecognizerInfo?.Culture})";
        }
        catch (Exception ex)
        {
            // No microphone, no recogniser, or a culture without a dictation engine.
            UnavailableReason = "Speech recognition is not available on this computer: " + ex.Message;
            _recognizer?.Dispose();
            _recognizer = null;
        }
    }

    public bool IsAvailable => _recognizer != null;
    public bool IsListening { get; private set; }
    public string? EngineInfo { get; }
    public string? UnavailableReason { get; }
    public TobiVoiceEngine Engine => _engine;

    /// <summary>A transcript was understood (or rejected) and Tobi decided what to do.</summary>
    public event Action<VoiceIntent>? IntentReceived;
    public event Action<string>? Status;

    /// <summary>Starts one utterance. Tobi's own speech is silenced first (anti echo-injection).</summary>
    public void StartListening()
    {
        if (_recognizer == null) { Status?.Invoke(UnavailableReason ?? "Speech recognition is not available."); return; }
        if (IsListening) return;
        _resumeReadingAfter = _speaker.IsReading && !_speaker.IsPaused();   // resume afterwards unless the user had paused
        _speaker.StopAnnouncements();
        _speaker.Pause();                 // document reading resumes after the utterance
        IsListening = true;
        Status?.Invoke("Listening — speak, then release.");
        try { _recognizer.RecognizeAsync(RecognizeMode.Single); }
        catch (Exception ex) { IsListening = false; Status?.Invoke("Could not start the microphone: " + ex.Message); }
    }

    /// <summary>Ends the utterance (the recogniser finalises what was said).</summary>
    public void StopListening()
    {
        if (!IsListening) return;
        IsListening = false;
        // RecognizeAsync(Single) completes on its own after end of speech; nothing to cancel here.
    }

    public void CancelListening()
    {
        if (!IsListening) return;
        IsListening = false;
        try { _recognizer?.RecognizeAsyncCancel(); } catch { }
        if (_resumeReadingAfter) _speaker.Resume();
    }

    private void OnRecognizeCompleted(object? sender, RecognizeCompletedEventArgs e)
    {
        IsListening = false;
        if (_resumeReadingAfter) _speaker.Resume();
        if (e.Error != null) { Status?.Invoke("Speech recognition stopped: " + e.Error.Message); return; }
        var text = e.Result?.Text;
        if (string.IsNullOrWhiteSpace(text))
        {
            Status?.Invoke("Nothing was heard.");
            return;
        }
        Status?.Invoke("Heard: " + text);
        var intent = _engine.Submit(text, VoiceSource.Microphone, _tick++);
        if (!string.IsNullOrEmpty(intent.SpokenReply)) _speaker.SpeakAnnouncement(intent.SpokenReply, interrupt: true);
        IntentReceived?.Invoke(intent);
    }

    /// <summary>Feeds a transcript from another (test) path; always the microphone source.</summary>
    public void SubmitTranscriptForTesting(string text)
    {
        var intent = _engine.Submit(text, VoiceSource.Microphone, _tick++);
        IntentReceived?.Invoke(intent);
    }

    public void Dispose()
    {
        try { _recognizer?.RecognizeAsyncCancel(); } catch { }
        _recognizer?.Dispose();
        _recognizer = null;
    }
}
