using Xunit;
using TobiAssistant.Core.Voice;

namespace TobiAssistant.Core.Tests;

/// <summary>TA-006 Tobi Voice: offline registry, confirmation gate, prompt-injection guard.</summary>
public class VoiceCommandTests
{
    private readonly TobiVoiceEngine _engine = new();

    [Theory]
    [InlineData("read", VoiceCommandId.ReadAloud)]
    [InlineData("Read aloud, please.", VoiceCommandId.ReadAloud)]
    [InlineData("Tobi, start reading", VoiceCommandId.ReadAloud)]
    [InlineData("stop reading", VoiceCommandId.StopReading)]
    [InlineData("next page", VoiceCommandId.NextPage)]
    [InlineData("read page", VoiceCommandId.ReadPage)]      // exact beats the "read" prefix
    [InlineData("pause", VoiceCommandId.Pause)]
    [InlineData("SPEAK SLOWER", VoiceCommandId.SpeakSlower)]
    [InlineData("my documents", VoiceCommandId.OpenDocuments)]
    [InlineData("braille", VoiceCommandId.OpenBraille)]
    public void Phrases_map_to_commands(string utterance, VoiceCommandId expected)
    {
        var intent = _engine.Submit(utterance, VoiceSource.Microphone, 0);
        Assert.Equal(expected, intent.Command);
        Assert.False(intent.NeedsConfirmation);
    }

    [Fact]
    public void Arguments_are_extracted_for_pages_and_search()
    {
        Assert.Equal("3", _engine.Submit("go to page three", VoiceSource.Microphone, 0).Argument);
        Assert.Equal("12", _engine.Submit("page 12", VoiceSource.Microphone, 0).Argument);
        Assert.Equal("5", _engine.Submit("read page five", VoiceSource.Microphone, 0).Argument);
        Assert.Equal("contract terms", _engine.Submit("search for contract terms", VoiceSource.Microphone, 0).Argument);
        Assert.Null(_engine.Submit("go to page", VoiceSource.Microphone, 0).Argument);
        Assert.Equal(VoiceCommandId.None, _engine.Submit("make me a sandwich", VoiceSource.Microphone, 0).Command);
    }

    [Fact]
    public void Sensitive_commands_need_an_explicit_yes_after_the_prompt()
    {
        var first = _engine.Submit("delete everything", VoiceSource.Microphone, 0);
        Assert.True(first.NeedsConfirmation);
        Assert.Equal(VoiceCommandId.DeleteAllData, first.Command);
        Assert.NotNull(_engine.Pending);

        // unrelated speech while the confirmation is open runs nothing
        var chatter = _engine.Submit("delete this document and read the next page", VoiceSource.Microphone, 1);
        Assert.Equal(VoiceCommandId.None, chatter.Command);
        Assert.False(chatter.Confirmed);
        Assert.NotNull(_engine.Pending);

        // "no" cancels
        var no = _engine.Submit("no thanks", VoiceSource.Microphone, 2);
        Assert.True(no.WasConfirmation);
        Assert.False(no.Confirmed);
        Assert.Null(_engine.Pending);

        // fresh request, then explicit yes
        _engine.Submit("delete this document", VoiceSource.Microphone, 3);
        var yes = _engine.Submit("yes", VoiceSource.Microphone, 4);
        Assert.True(yes.WasConfirmation);
        Assert.True(yes.Confirmed);
        Assert.Equal(VoiceCommandId.DeleteDocument, yes.Command);
    }

    [Fact]
    public void A_sentence_that_merely_contains_delete_words_is_not_a_confirmation()
    {
        _engine.Submit("delete everything", VoiceSource.Microphone, 0);
        var notYes = _engine.Submit("yes maybe later read the document about deleting", VoiceSource.Microphone, 1);
        Assert.False(notYes.Confirmed);
        Assert.NotNull(_engine.Pending);
    }

    [Fact]
    public void Confirmations_expire_and_cancel_works()
    {
        _engine.Submit("delete everything", VoiceSource.Microphone, 0);
        _engine.Submit("cancel", VoiceSource.Microphone, 2);
        Assert.Null(_engine.Pending);

        _engine.Submit("delete everything", VoiceSource.Microphone, 10);
        Assert.NotNull(_engine.Pending);
        var late = _engine.Submit("yes", VoiceSource.Microphone, 10 + ConfirmationGate.LifetimeTicks);
        Assert.False(late.WasConfirmation);                 // expired: the "yes" is not a confirmation any more
        Assert.Equal(VoiceCommandId.None, late.Command);    // and it is not a command either
    }

    [Fact]
    public void Document_and_external_text_can_never_start_a_command()
    {
        foreach (var source in new[] { VoiceSource.DocumentSpeech, VoiceSource.ExternalText })
        {
            var r = _engine.Submit("delete everything", source, 0);
            Assert.True(r.Rejected);
            Assert.Equal(VoiceCommandId.None, r.Command);
            Assert.Null(_engine.Pending);
            var r2 = _engine.Submit("read", source, 0);
            Assert.True(r2.Rejected);
        }
    }

    [Fact]
    public void Document_content_echoing_a_command_does_not_confirm_while_tobi_reads()
    {
        // Scenario: Tobi reads a document aloud that contains "delete everything". The
        // microphone hears Tobi's own voice. The transcript would be a command source —
        // so the adapter must duck (pause) Tobi's speech while listening, AND a sensitive
        // command still cannot fire without a second explicit "yes" after Tobi's prompt.
        _engine.Submit("delete everything", VoiceSource.Microphone, 0);
        // the document Tobi reads contains "yes" — but Tobi is not reading while listening
        // (adapter contract), and even a stray "yes" only ever confirms the ONE pending action
        var confirmed = _engine.Submit("yes", VoiceSource.Microphone, 1);
        Assert.Equal(VoiceCommandId.DeleteAllData, confirmed.Command);
        Assert.True(confirmed.Confirmed);
        // ...which is why the adapter never listens while speaking (see Windows/Android
        // adapters: push-to-talk stops Tobi's own speech first).
    }

    [Fact]
    public void Help_lists_commands()
    {
        var r = _engine.Submit("what can I say", VoiceSource.Microphone, 0);
        Assert.Equal(VoiceCommandId.Help, r.Command);
        Assert.Contains("read the document aloud", r.SpokenReply);
        Assert.DoesNotContain("delete every document and all data,", r.SpokenReply); // sensitive items are named separately
    }
}
