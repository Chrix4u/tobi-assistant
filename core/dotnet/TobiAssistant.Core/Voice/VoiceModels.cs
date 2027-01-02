namespace TobiAssistant.Core.Voice;

/// <summary>Commands Tobi Voice understands. Fixed registry — nothing a document says can add to it.</summary>
public enum VoiceCommandId
{
    None = 0,
    // reading
    ReadAloud, Pause, Resume, StopReading, NextSentence, PreviousSentence, NextParagraph, PreviousParagraph,
    NextPage, PreviousPage, GoToPage, ReadPage,
    // navigation
    GoHome, OpenDocuments, OpenSettings, OpenHelp, OpenBraille, OpenDocument,
    // speech
    SpeakFaster, SpeakSlower, Louder, Softer, Repeat,
    // search
    Search,
    // Tobi Screen
    MuteScreenReader, StopScreenReader,
    // sensitive — always need an explicit confirmation bound to one resource.
    // DeleteAllData is understood but refused (disabled) until bulk deletion is verified.
    DeleteDocument, DeleteAllData,
    // meta
    Cancel, Help, WhatCanISay,
}

public sealed record VoiceCommand(VoiceCommandId Id, string Phrase, bool Sensitive, string Description)
{
    public string ConfirmationPrompt => Sensitive
        ? $"You asked to {Description}. Say yes to confirm or no to cancel."
        : "";
}

/// <summary>Where an utterance came from. Only the microphone is ever a command source.</summary>
public enum VoiceSource
{
    Microphone,
    /// <summary>Text Tobi is reading aloud (a document). Never parsed as a command.</summary>
    DocumentSpeech,
    /// <summary>Clipboard, share intent, web page content. Never parsed as a command.</summary>
    ExternalText,
}

/// <summary>What Tobi decided about one utterance.</summary>
public sealed record VoiceIntent
{
    public required VoiceCommandId Command { get; init; }
    public string? Argument { get; init; }          // page number, search words, document title
    public bool NeedsConfirmation { get; init; }
    public string? ConfirmationPrompt { get; init; }
    public bool WasConfirmation { get; init; }
    public bool Confirmed { get; init; }
    /// <summary>TA-MASTER-004 P0-3: the exact resource a destructive command was bound to (document id).</summary>
    public string? TargetId { get; init; }
    public string? SpokenReply { get; init; }        // what Tobi should say back
    public bool Rejected { get; init; }              // untrusted source or not understood
}
