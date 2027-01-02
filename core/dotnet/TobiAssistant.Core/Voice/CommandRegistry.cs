using System.Globalization;

namespace TobiAssistant.Core.Voice;

/// <summary>
/// Tobi Voice (TA-006): a fixed, offline command registry and the intent
/// logic behind it. There is no language model and no network: an utterance
/// is normalised and matched against phrases. Security rules implemented here
/// and covered by tests:
///  - only <see cref="VoiceSource.Microphone"/> utterances can become commands;
///  - sensitive actions (delete) need an explicit "yes" AFTER a confirmation
///    prompt — a sentence that merely contains the words is never enough;
///  - a pending confirmation expires;
///  - nothing in a document, web page or clipboard can reach the parser as a
///    trusted source, so embedded "instructions" cannot start device actions.
/// </summary>
public sealed class CommandRegistry
{
    private static readonly (VoiceCommandId Id, string[] Phrases, bool Sensitive, string Description)[] Spec =
    {
        (VoiceCommandId.ReadAloud, new[] { "read", "read aloud", "start reading", "read this", "read the document", "play" }, false, "read the document aloud"),
        (VoiceCommandId.Pause, new[] { "pause", "pause reading" }, false, "pause reading"),
        (VoiceCommandId.Resume, new[] { "resume", "continue", "continue reading", "keep reading" }, false, "resume reading"),
        (VoiceCommandId.StopReading, new[] { "stop", "stop reading", "be quiet", "quiet" }, false, "stop reading"),
        (VoiceCommandId.NextSentence, new[] { "next sentence", "next line" }, false, "go to the next sentence"),
        (VoiceCommandId.PreviousSentence, new[] { "previous sentence", "last sentence", "back a sentence", "previous line" }, false, "go to the previous sentence"),
        (VoiceCommandId.NextParagraph, new[] { "next paragraph" }, false, "go to the next paragraph"),
        (VoiceCommandId.PreviousParagraph, new[] { "previous paragraph", "last paragraph" }, false, "go to the previous paragraph"),
        (VoiceCommandId.NextPage, new[] { "next page" }, false, "go to the next page"),
        (VoiceCommandId.PreviousPage, new[] { "previous page", "last page" }, false, "go to the previous page"),
        (VoiceCommandId.GoToPage, new[] { "go to page", "page" }, false, "go to a page"),
        (VoiceCommandId.ReadPage, new[] { "read page" }, false, "read a page"),
        (VoiceCommandId.GoHome, new[] { "home", "go home", "go to home" }, false, "go to the home screen"),
        (VoiceCommandId.OpenDocuments, new[] { "documents", "my documents", "open documents", "show documents", "library" }, false, "open the document list"),
        (VoiceCommandId.OpenSettings, new[] { "settings", "open settings" }, false, "open settings"),
        (VoiceCommandId.OpenHelp, new[] { "help", "open help", "quick start" }, false, "open help"),
        (VoiceCommandId.OpenBraille, new[] { "braille", "open braille" }, false, "open the Braille editor"),
        (VoiceCommandId.SpeakFaster, new[] { "faster", "speak faster", "speed up" }, false, "speak faster"),
        (VoiceCommandId.SpeakSlower, new[] { "slower", "speak slower", "slow down" }, false, "speak slower"),
        (VoiceCommandId.Repeat, new[] { "repeat", "say that again", "again" }, false, "repeat the last sentence"),
        (VoiceCommandId.Search, new[] { "search for", "find", "search" }, false, "search the document"),
        (VoiceCommandId.MuteScreenReader, new[] { "mute", "mute screen reader", "silence" }, false, "mute screen reader speech"),
        (VoiceCommandId.StopScreenReader, new[] { "stop screen reader", "turn off screen reader" }, false, "stop the screen reader"),
        (VoiceCommandId.Cancel, new[] { "cancel", "never mind", "forget it" }, false, "cancel"),
        (VoiceCommandId.Help, new[] { "what can i say", "voice help", "commands" }, false, "hear the list of voice commands"),
        (VoiceCommandId.DeleteDocument, new[] { "delete this document", "delete document", "delete the document" }, true, "delete the open document"),
        (VoiceCommandId.DeleteAllData, new[] { "delete everything", "delete all my documents", "delete all data", "erase everything" }, true, "delete every document and all data"),
    };

    public static readonly IReadOnlyList<VoiceCommand> Commands = Spec.Select(s => new VoiceCommand(s.Id, s.Phrases[0], s.Sensitive, s.Description)).ToList();

    public static IReadOnlyList<string> Phrases(VoiceCommandId id) =>
        Spec.First(s => s.Id == id).Phrases;

    public static VoiceCommand? Find(VoiceCommandId id) => Commands.FirstOrDefault(c => c.Id == id);

    public static string Normalize(string text)
    {
        var chars = (text ?? "").ToLowerInvariant()
            .Replace('’', '\'').Replace('–', ' ').Replace('—', ' ')
            .Where(c => char.IsLetterOrDigit(c) || c == ' ' || c == '\'')
            .ToArray();
        return string.Join(' ', new string(chars).Split(' ', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries));
    }

    /// <summary>Longest phrase that the utterance equals or starts with ("please" and polite fillers are ignored).</summary>
    public static (VoiceCommandId Id, string Tail)? Match(string utterance)
    {
        var text = Normalize(utterance);
        foreach (var filler in new[] { "please ", "tobi ", "hey tobi ", "ok tobi " })
            while (text.StartsWith(filler, StringComparison.Ordinal)) text = text[filler.Length..].Trim();
        text = text.TrimEnd('.', '!', '?', ',').Trim();
        if (text.Length == 0) return null;
        // exact match wins outright
        foreach (var s in Spec)
            foreach (var phrase in s.Phrases)
                if (text == phrase) return (s.Id, "");
        // otherwise the longest phrase the utterance starts with
        (VoiceCommandId Id, string Tail, int Matched)? best = null;
        foreach (var s in Spec)
            foreach (var phrase in s.Phrases)
                if (text.StartsWith(phrase + " ", StringComparison.Ordinal) &&
                    (best == null || phrase.Length > best.Value.Matched))
                    best = (s.Id, text[(phrase.Length + 1)..].Trim(), phrase.Length);
        return best == null ? null : (best.Value.Id, best.Value.Tail);
    }
}

/// <summary>Pending sensitive action: must be confirmed by an explicit yes before it expires.</summary>
public sealed class ConfirmationGate
{
    public const int LifetimeTicks = 30; // 30 ticks × 1 s
    public PendingConfirmation? Pending { get; private set; }

    public PendingConfirmation Request(VoiceCommand command, string? argument, int nowTick)
    {
        Pending = new PendingConfirmation(command.Id, argument, command.ConfirmationPrompt, nowTick + LifetimeTicks);
        return Pending;
    }

    /// <summary>Resolves a reply to the pending confirmation. "Confirm"/"yes"/"yes do it" accept; "no"/"cancel" reject; anything else keeps it pending.</summary>
    public (bool Resolved, bool Confirmed) Resolve(string utterance)
    {
        if (Pending == null) return (false, false);
        var text = CommandRegistry.Normalize(utterance).TrimEnd('.', '!', '?').Trim();
        var yes = text is "yes" or "yes please" or "confirm" or "confirmed" or "do it" or "yes do it" || (text.StartsWith("yes") && text.Length <= 12 && !text.Contains(" no"));
        if (yes) { Pending = null; return (true, true); }
        var no = text is "no" or "no thanks" or "cancel" or "don't" or "do not" || text.StartsWith("no ") || text.StartsWith("cancel");
        if (no) { Pending = null; return (true, false); }
        return (false, false);
    }

    public void Expire(int nowTick)
    {
        if (Pending != null && nowTick >= Pending.ExpiresAtTick) Pending = null;
    }

    public void Clear() => Pending = null;
}

/// <summary>Turns one microphone transcript into a decision. The only public entry point is <see cref="Submit"/>.</summary>
public sealed class TobiVoiceEngine
{
    private readonly ConfirmationGate _gate = new();
    public PendingConfirmation? Pending => _gate.Pending;

    /// <summary>Submits an utterance. Untrusted sources are rejected before any parsing happens.</summary>
    public VoiceIntent Submit(string utterance, VoiceSource source, int nowTick)
    {
        if (source != VoiceSource.Microphone)
            return new VoiceIntent { Command = VoiceCommandId.None, Rejected = true, SpokenReply = "Ignored: only the microphone can give Tobi commands." };
        _gate.Expire(nowTick);

        // 1. A pending confirmation is answered first — nothing else runs while it is open.
        if (_gate.Pending is { } pendingNow)
        {
            var pendingId = pendingNow.Command;
            var (resolved, confirmed) = _gate.Resolve(utterance);
            if (resolved)
                return new VoiceIntent
                {
                    Command = pendingId,
                    WasConfirmation = true, Confirmed = confirmed, NeedsConfirmation = false,
                    SpokenReply = confirmed ? "Confirmed." : "Cancelled."
                };
            if (CommandRegistry.Match(utterance) is { } m && m.Id == VoiceCommandId.Cancel)
            {
                _gate.Clear();
                return new VoiceIntent { Command = VoiceCommandId.Cancel, WasConfirmation = true, Confirmed = false, SpokenReply = "Cancelled." };
            }
            return new VoiceIntent { Command = VoiceCommandId.None, SpokenReply = "Please say yes to confirm, or no to cancel." };
        }

        // 2. Ordinary command.
        if (CommandRegistry.Match(utterance) is not { } match) return NotUnderstood();
        var command = CommandRegistry.Find(match.Id)!;
        var intent = new VoiceIntent { Command = match.Id };
        switch (match.Id)
        {
            case VoiceCommandId.GoToPage:
            case VoiceCommandId.ReadPage:
            {
                var number = FirstNumber(match.Tail);
                if (number == null) return new VoiceIntent { Command = match.Id, SpokenReply = "Which page? Say the page number." };
                return intent with { Argument = number.Value.ToString(CultureInfo.InvariantCulture) };
            }
            case VoiceCommandId.Search:
            {
                var query = match.Tail.Trim();
                if (query.Length == 0) return new VoiceIntent { Command = match.Id, SpokenReply = "Search for what?" };
                return intent with { Argument = query };
            }
            case VoiceCommandId.Help:
            case VoiceCommandId.WhatCanISay:
                return intent with { SpokenReply = "You can say: " + string.Join(", ", CommandRegistry.Commands.Where(c => !c.Sensitive).Select(c => c.Description)) + ", and, after confirmation, delete this document or delete everything." };
            case VoiceCommandId.DeleteDocument:
            case VoiceCommandId.DeleteAllData:
            {
                var pending = _gate.Request(command, match.Tail, nowTick);
                return intent with { NeedsConfirmation = true, ConfirmationPrompt = pending.Prompt, SpokenReply = pending.Prompt };
            }
            default:
                return intent;
        }
    }

    private static VoiceIntent NotUnderstood() => new()
    {
        Command = VoiceCommandId.None,
        SpokenReply = "I did not understand. Say help to hear what you can ask for."
    };

    /// <summary>"page three" → 3; "page 12" → 12; digits and a few spoken numbers.</summary>
    public static int? FirstNumber(string text)
    {
        var words = CommandRegistry.Normalize(text).Split(' ', StringSplitOptions.RemoveEmptyEntries);
        var ones = new Dictionary<string, int>
        {
            ["zero"] = 0, ["one"] = 1, ["two"] = 2, ["three"] = 3, ["four"] = 4, ["five"] = 5, ["six"] = 6, ["seven"] = 7, ["eight"] = 8, ["nine"] = 9,
            ["ten"] = 10, ["eleven"] = 11, ["twelve"] = 12, ["thirteen"] = 13, ["fourteen"] = 14, ["fifteen"] = 15, ["sixteen"] = 16, ["seventeen"] = 17,
            ["eighteen"] = 18, ["nineteen"] = 19, ["twenty"] = 20, ["thirty"] = 30, ["forty"] = 40, ["fifty"] = 50, ["sixty"] = 60, ["seventy"] = 70,
            ["eighty"] = 80, ["ninety"] = 90, ["hundred"] = 100,
        };
        foreach (var w in words)
        {
            if (int.TryParse(w, NumberStyles.Integer, CultureInfo.InvariantCulture, out var n) && n >= 0) return n;
            if (ones.TryGetValue(w, out var v)) return v;
        }
        return null;
    }
}
