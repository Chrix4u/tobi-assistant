using System;
using System.Collections.Generic;
using System.Linq;
using System.Speech.Synthesis;
using System.Threading;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Windows TTS (core/contracts: ITextToSpeechEngine v1) built on the system's
/// installed voices. Supports true Pause/Resume, live rate/pitch changes and
/// voice selection. Reading and status announcements are kept separate so
/// progress messages never clobber the document being read.
/// </summary>
public sealed class SpeakerService : IDisposable
{
    private readonly SpeechSynthesizer _synthesizer = new();
    private readonly object _lock = new();
    private readonly EventWaitHandle _sentenceDone = new AutoResetEvent(false);
    private Prompt? _currentPrompt;

    public bool IsReading { get; private set; }

    public sealed class ReadingRequest
    {
        public required IReadOnlyList<string> Sentences { get; init; }
        public required int StartIndex { get; init; }
        public required Action<int> OnSentenceStarted { get; init; }
        public required Action OnFinished { get; init; }
    }

    private CancellationTokenSource? _cancellationToken;

    public event Action<string>? StatusSpoken;

    public SpeakerService()
    {
        _synthesizer.SpeakCompleted += OnPromptCompleted;
    }

    public IList<string> AvailableVoices() =>
        _synthesizer.GetInstalledVoices()
            .Where(v => v.Enabled)
            .Select(v => v.VoiceInfo.Name)
            .ToList();

    public void ApplySettings(TobiSettings settings)
    {
        lock (_lock)
        {
            _synthesizer.Rate = MapRate(settings.SpeechRate);
            try
            {
                if (settings.VoiceName is null)
                {
                    _synthesizer.SelectVoiceByHints(VoiceGender.NotSet, VoiceAge.NotSet);
                }
                else
                {
                    _synthesizer.SelectVoice(settings.VoiceName);
                }
            }
            catch { /* unknown voice: keep the current one */ }
        }
    }

    private static int MapRate(double rate) =>
        Math.Clamp((int)Math.Round((rate - 1.0) * 5.0), -10, 10);

    /// <summary>Announces a short status message (only when not reading).</summary>
    public void Say(string message)
    {
        if (IsReading) return;
        try
        {
            lock (_lock)
            {
                _synthesizer.SpeakAsyncCancelAll();
                var prompt = new Prompt(message);
                _currentPrompt = prompt; // status prompts also complete here
                _synthesizer.SpeakAsync(prompt);
            }
            StatusSpoken?.Invoke(message);
        }
        catch { /* TTS must never crash the app */ }
    }

    private void OnPromptCompleted(object? sender, SpeakCompletedEventArgs e)
    {
        if (e?.Prompt != null && ReferenceEquals(e.Prompt, _currentPrompt))
        {
            _currentPrompt = null;
            _sentenceDone.Set();
        }
    }

    /// <summary>
    /// Reads sentences aloud one at a time on a background thread. Pause()
    /// freezes mid-sentence; StopReading() cancels. OnSentenceStarted fires
    /// with the global index before each sentence (for highlight sync).
    /// </summary>
    public void StartReading(ReadingRequest request)
    {
        StopReading();
        var tokenSource = new CancellationTokenSource();
        _cancellationToken = tokenSource;
        IsReading = true;

        var thread = new Thread(() => ReadLoop(request, tokenSource.Token)) { IsBackground = true };
        thread.Start();
    }

    private void ReadLoop(ReadingRequest request, CancellationToken token)
    {
        try
        {
            for (var i = request.StartIndex; i < request.Sentences.Count; i++)
            {
                if (token.IsCancellationRequested) break;
                request.OnSentenceStarted(i);
                SpeakOneBlocking(request.Sentences[i], token);
            }
        }
        catch { /* engine hiccup: stop quietly */ }
        finally
        {
            IsReading = false;
            try { request.OnFinished(); } catch { }
        }
    }

    private void SpeakOneBlocking(string text, CancellationToken token)
    {
        lock (_lock)
        {
            var prompt = new Prompt(text);
            _currentPrompt = prompt;
            _synthesizer.SpeakAsync(prompt);
        }
        while (!token.IsCancellationRequested && !_sentenceDone.WaitOne(200))
        {
            // Poll so cancellation stays responsive.
        }
        if (token.IsCancellationRequested)
        {
            lock (_lock)
            {
                _synthesizer.SpeakAsyncCancelAll();
                _currentPrompt = null;
            }
        }
    }

    public void Pause() { try { _synthesizer.Pause(); } catch { } }
    public void Resume() { try { _synthesizer.Resume(); } catch { } }
    public bool IsPaused() => _synthesizer.State == SynthesizerState.Paused;

    public void StopReading()
    {
        _cancellationToken?.Cancel();
        try
        {
            _synthesizer.SpeakAsyncCancelAll();
            _synthesizer.Resume();
        }
        catch { }
        IsReading = false;
    }

    public void Dispose()
    {
        StopReading();
        _synthesizer.SpeakCompleted -= OnPromptCompleted;
        _synthesizer.Dispose();
        _sentenceDone.Dispose();
    }
}
