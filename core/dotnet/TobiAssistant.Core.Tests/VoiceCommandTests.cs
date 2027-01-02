using Xunit;
using TobiAssistant.Core.Screen;
using TobiAssistant.Core.Voice;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// TA-MASTER-004 P0-2/P0-3/P0-6: time-based confirmation expiry, confirmations bound
/// to one document, bulk deletion disabled, delayed and context-changed confirmations.
/// </summary>
public class VoiceConfirmationTests
{
    private sealed class FakeClock : IMonotonicClock
    {
        public long ElapsedMs { get; set; }
    }

    private const string DocA = "documents/42";
    private const string DocB = "documents/43";

    private static (TobiVoiceEngine engine, FakeClock clock) New()
    {
        var clock = new FakeClock();
        return (new TobiVoiceEngine(() => clock.ElapsedMs), clock);
    }

    [Fact]
    public void Confirmation_expires_after_30_seconds_of_monotonic_time_not_after_N_utterances()
    {
        var (engine, clock) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.NotNull(engine.Pending);
        var expiresAt = engine.Pending!.ExpiresAtMs;
        Assert.Equal(30_000, expiresAt);                       // clock starts at 0

        // many utterances inside the window do not expire it
        for (var i = 0; i < 10; i++) engine.Submit("still there?", VoiceSource.Microphone, new VoiceContext(DocA));
        clock.ElapsedMs = 29_999;
        var justInTime = engine.Submit("yes", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.True(justInTime.WasConfirmation);
        Assert.True(justInTime.Confirmed);
        Assert.Equal(DocA, justInTime.TargetId);
    }

    [Fact]
    public void A_delayed_yes_is_not_a_confirmation()
    {
        var (engine, clock) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        clock.ElapsedMs = 30_001;
        var late = engine.Submit("yes", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.False(late.WasConfirmation);
        Assert.Equal(VoiceCommandId.None, late.Command);
        Assert.Null(engine.Pending);
        Assert.Contains("expired", late.SpokenReply);
    }

    [Fact]
    public void Confirmation_is_bound_to_the_document_that_was_open()
    {
        var (engine, _) = New();
        var first = engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.True(first.NeedsConfirmation);
        Assert.Equal(DocA, first.TargetId);
        var yes = engine.Submit("yes", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.True(engine.IsConfirmationValidFor(yes, new VoiceContext(DocA)));
        Assert.False(engine.IsConfirmationValidFor(yes, new VoiceContext(DocB)));
        Assert.False(engine.IsConfirmationValidFor(yes, VoiceContext.None));
    }

    [Fact]
    public void Changing_the_open_document_invalidates_the_pending_confirmation()
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        // the user opens another document, then says yes
        var yes = engine.Submit("yes", VoiceSource.Microphone, new VoiceContext(DocB));
        Assert.False(yes.WasConfirmation);
        Assert.False(yes.Confirmed);
        Assert.Equal(VoiceCommandId.None, yes.Command);
        Assert.Null(engine.Pending);
        Assert.Contains("changed", yes.SpokenReply);
        Assert.Contains("Nothing was done", yes.SpokenReply);
    }

    [Fact]
    public void The_ui_can_drop_a_pending_confirmation_the_moment_the_document_changes()
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.False(engine.InvalidateConfirmation(new VoiceContext(DocA)));   // same document: still pending
        Assert.NotNull(engine.Pending);
        Assert.True(engine.InvalidateConfirmation(new VoiceContext(DocB)));    // another document: dropped at once
        Assert.Null(engine.Pending);
        Assert.False(engine.InvalidateConfirmation(new VoiceContext(DocB)));   // nothing left to drop
    }

    [Theory]
    [InlineData("yes")]
    [InlineData("yes please")]
    [InlineData("confirm")]
    [InlineData("confirmed")]
    [InlineData("do it")]
    [InlineData("Yes.")]
    public void A_clean_yes_confirms(string reply)
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        var r = engine.Submit(reply, VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.True(r.WasConfirmation);
        Assert.True(r.Confirmed);
        Assert.Equal(DocA, r.TargetId);
    }

    [Theory]
    [InlineData("yes delete the other document")]
    [InlineData("yes maybe later")]
    [InlineData("yesterday")]
    [InlineData("confirm nothing")]
    [InlineData("do it later")]
    [InlineData("confirmed but not yet")]
    public void A_yes_with_other_words_attached_never_confirms(string reply)
    {
        // The confirmation is for ONE action on ONE document; a reply that names something else is not a yes.
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        var r = engine.Submit(reply, VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.False(r.Confirmed);
        Assert.False(r.WasConfirmation);
        Assert.NotNull(engine.Pending);                        // still waiting for a clean answer
        Assert.Contains("yes to confirm", r.SpokenReply);
    }

    [Theory]
    [InlineData("no")]
    [InlineData("no thanks")]
    [InlineData("no idea")]          // ambiguous words on the safe side: treated as "no", never as "yes"
    [InlineData("cancel")]
    [InlineData("Cancel it")]
    [InlineData("don't")]
    [InlineData("do not")]
    public void A_clean_no_cancels(string reply)
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        var r = engine.Submit(reply, VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.True(r.WasConfirmation);
        Assert.False(r.Confirmed);
        Assert.Equal(VoiceCommandId.DeleteDocument, r.Command);   // the cancelled action is reported, not executed
        Assert.Equal(DocA, r.TargetId);
        Assert.Null(engine.Pending);
    }

    [Fact]
    public void A_confirmed_delete_intent_is_only_valid_for_its_own_document()
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        var yes = engine.Submit("yes", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.Equal(VoiceCommandId.DeleteDocument, yes.Command);
        Assert.True(engine.IsConfirmationValidFor(yes, new VoiceContext(DocA)));
        Assert.False(engine.IsConfirmationValidFor(yes, new VoiceContext(DocB)));
        Assert.False(engine.IsConfirmationValidFor(yes, VoiceContext.None));
        // a "no" is never valid for execution
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        var no = engine.Submit("no", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.False(engine.IsConfirmationValidFor(no, new VoiceContext(DocA)));
    }

    [Fact]
    public void Deleting_a_document_requires_an_open_document_to_bind_to()
    {
        var (engine, _) = New();
        var r = engine.Submit("delete this document", VoiceSource.Microphone, VoiceContext.None);
        Assert.False(r.NeedsConfirmation);
        Assert.Null(engine.Pending);
        Assert.Contains("No document is open", r.SpokenReply);
    }

    [Fact]
    public void Bulk_deletion_by_voice_is_disabled()
    {
        var (engine, _) = New();
        foreach (var phrase in new[] { "delete everything", "delete all my documents", "delete all data", "erase everything" })
        {
            var r = engine.Submit(phrase, VoiceSource.Microphone, new VoiceContext(DocA));
            Assert.Equal(VoiceCommandId.None, r.Command);
            Assert.False(r.NeedsConfirmation);
            Assert.Null(engine.Pending);
            Assert.Contains("not available", r.SpokenReply);
        }
        // and a later "yes" confirms nothing
        var yes = engine.Submit("yes", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.False(yes.WasConfirmation);
    }

    [Fact]
    public void Basic_phrase_matching_and_argument_extraction_still_work()
    {
        var (engine, _) = New();
        Assert.Equal(VoiceCommandId.ReadAloud, engine.Submit("Read aloud, please.", VoiceSource.Microphone, VoiceContext.None).Command);
        Assert.Equal(VoiceCommandId.ReadPage, engine.Submit("read page", VoiceSource.Microphone, VoiceContext.None).Command);
        Assert.Equal("3", engine.Submit("go to page three", VoiceSource.Microphone, VoiceContext.None).Argument);
        Assert.Equal("5", engine.Submit("read page five", VoiceSource.Microphone, VoiceContext.None).Argument);
        Assert.Equal("contract terms", engine.Submit("search for contract terms", VoiceSource.Microphone, VoiceContext.None).Argument);
        Assert.Equal(VoiceCommandId.None, engine.Submit("make me a sandwich", VoiceSource.Microphone, VoiceContext.None).Command);
    }

    [Fact]
    public void A_pending_confirmation_blocks_other_commands_until_answered()
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        var chatter = engine.Submit("delete this document and read the next page", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.Equal(VoiceCommandId.None, chatter.Command);
        Assert.False(chatter.Confirmed);
        Assert.NotNull(engine.Pending);
        var notYes = engine.Submit("yes maybe later read the document about deleting", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.False(notYes.Confirmed);
        var no = engine.Submit("no thanks", VoiceSource.Microphone, new VoiceContext(DocA));
        Assert.True(no.WasConfirmation);
        Assert.False(no.Confirmed);
        Assert.Null(engine.Pending);
    }

    [Fact]
    public void Document_and_external_text_can_never_start_a_command_or_a_confirmation()
    {
        var (engine, _) = New();
        engine.Submit("delete this document", VoiceSource.Microphone, new VoiceContext(DocA));
        foreach (var source in new[] { VoiceSource.DocumentSpeech, VoiceSource.ExternalText })
        {
            var yes = engine.Submit("yes", source, new VoiceContext(DocA));
            Assert.True(yes.Rejected);
            Assert.False(yes.Confirmed);
            Assert.NotNull(engine.Pending);
            var r = engine.Submit("read", source, new VoiceContext(DocA));
            Assert.True(r.Rejected);
        }
    }

    [Fact]
    public void Help_no_longer_advertises_bulk_deletion()
    {
        var (engine, _) = New();
        var help = engine.Submit("what can I say", VoiceSource.Microphone, VoiceContext.None).SpokenReply;
        Assert.Contains("delete this document", help);
        Assert.DoesNotContain("delete everything", help);
    }
}

/// <summary>TA-MASTER-004 P0-4: protected-field policy and stale-focus guard.</summary>
public class ProtectedFieldPolicyTests
{
    [Theory]
    [InlineData(true, false, FocusProtection.Safe)]
    [InlineData(true, true, FocusProtection.Protected)]
    [InlineData(false, false, FocusProtection.Unknown)]
    [InlineData(false, true, FocusProtection.Unknown)]
    public void Unknown_password_status_is_as_protected_as_a_known_password(bool known, bool isPassword, FocusProtection expected)
    {
        var p = ProtectedFieldPolicy.Decide(known, isPassword);
        Assert.Equal(expected, p);
        Assert.Equal(expected == FocusProtection.Safe, ProtectedFieldPolicy.MayReadValue(p));
        Assert.Equal(expected == FocusProtection.Safe, ProtectedFieldPolicy.MayEcho(p));
    }

    [Fact]
    public void Nothing_is_echoed_or_read_until_a_focus_observation_proves_it_safe()
    {
        var guard = new FocusGuard();
        Assert.Equal(FocusProtection.Unknown, guard.Protection);
        Assert.False(guard.CanEcho("edit1"));
        Assert.False(guard.CanReadText("edit1"));
    }

    [Fact]
    public void Echo_is_allowed_only_for_the_control_that_has_focus()
    {
        var guard = new FocusGuard();
        guard.Observe("edit1", FocusProtection.Safe);
        Assert.True(guard.CanEcho("edit1"));
        Assert.True(guard.CanReadText("edit1"));
        Assert.False(guard.CanEcho("edit2"));
        Assert.False(guard.CanEcho(null));
    }

    [Fact]
    public void A_focus_change_that_could_not_be_mapped_fails_closed()
    {
        // The user was typing in a normal edit; focus moves to a password box and the
        // focus event cannot be mapped (element vanished / access denied).
        var guard = new FocusGuard();
        guard.Observe("edit1", FocusProtection.Safe);
        Assert.True(guard.CanEcho("edit1"));
        guard.Observe(null, FocusProtection.Unknown);
        Assert.Equal(FocusProtection.Unknown, guard.Protection);
        Assert.False(guard.CanEcho("edit1"));       // stale knowledge is never reused
        Assert.False(guard.CanReadText("edit1"));
    }

    [Fact]
    public void A_known_password_field_never_echoes_or_reads()
    {
        var guard = new FocusGuard();
        guard.Observe("pw", FocusProtection.Protected);
        Assert.False(guard.CanEcho("pw"));
        Assert.False(guard.CanReadText("pw"));
        Assert.False(guard.CanEcho("edit1"));
    }

    [Fact]
    public void A_stale_text_event_from_the_previous_control_is_refused()
    {
        var guard = new FocusGuard();
        guard.Observe("edit1", FocusProtection.Safe);
        guard.Observe("edit2", FocusProtection.Safe);
        Assert.False(guard.CanReadText("edit1"));
        Assert.True(guard.CanReadText("edit2"));
    }
}

/// <summary>
/// TA-MASTER-004 P0-1/P0-6: microphone capture ends on release; cancellation, timeouts,
/// lifecycle stops and late callbacks behave safely.
/// </summary>
public class PushToTalkSessionTests
{
    private sealed class Clock
    {
        public long Ms;
        public long Now() => Ms;
    }

    private static (PushToTalkSession session, Clock clock, List<PushToTalkOutcome> outcomes) New(int finalizeMs = 2500, int maxMs = 30_000)
    {
        var clock = new Clock();
        var outcomes = new List<PushToTalkOutcome>();
        var session = new PushToTalkSession(clock.Now, finalizeMs, maxMs);
        session.Completed += outcomes.Add;
        return (session, clock, outcomes);
    }

    [Fact]
    public void Releasing_the_button_ends_capture_and_a_final_transcript_completes_the_session()
    {
        var (session, clock, outcomes) = New();
        var id = session.Begin();
        Assert.True(session.IsMicrophoneOpen);
        session.OnPartial(id, "pa");
        session.Release();
        Assert.False(session.IsMicrophoneOpen);              // capture is over the moment the button is released
        Assert.Equal(PushToTalkState.Finalizing, session.State);
        session.OnFinal(id, "pause");
        var o = Assert.Single(outcomes);
        Assert.Equal(id, o.SessionId);
        Assert.Equal("pause", o.Transcript);
        Assert.Equal(PushToTalkReason.FinalResult, o.Reason);
        Assert.Equal(PushToTalkState.Idle, session.State);
    }

    [Fact]
    public void No_final_after_release_uses_the_last_partial_then_reports_nothing_heard()
    {
        var (session, clock, outcomes) = New(finalizeMs: 2000);
        var id = session.Begin();
        session.OnPartial(id, "next pa");
        session.Release();
        clock.Ms = 1999; session.Tick();
        Assert.Empty(outcomes);                               // still waiting inside the window
        clock.Ms = 2001; session.Tick();
        var o = Assert.Single(outcomes);
        Assert.Equal("next pa", o.Transcript);
        Assert.Equal(PushToTalkReason.PartialResult, o.Reason);
        Assert.False(o.IsFinalTranscript);

        session.Begin();
        session.Release();
        clock.Ms = 5000; session.Tick();
        Assert.Equal(PushToTalkReason.NothingHeard, outcomes[^1].Reason);
        Assert.Null(outcomes[^1].Transcript);
    }

    [Fact]
    public void Holding_the_button_too_long_times_out()
    {
        var (session, clock, outcomes) = New(maxMs: 5000);
        session.Begin();
        clock.Ms = 4999; session.Tick();
        Assert.Empty(outcomes);
        Assert.True(session.IsMicrophoneOpen);
        clock.Ms = 5001; session.Tick();
        var o = Assert.Single(outcomes);
        Assert.Equal(PushToTalkReason.CaptureTimeout, o.Reason);
        Assert.False(session.IsMicrophoneOpen);
    }

    [Fact]
    public void Cancel_ignores_every_late_callback_from_the_cancelled_session()
    {
        var (session, _, outcomes) = New();
        var old = session.Begin();
        session.Cancel();
        Assert.Equal(PushToTalkReason.Cancelled, Assert.Single(outcomes).Reason);

        session.OnFinal(old, "delete this document");        // late callback: must be ignored
        session.OnPartial(old, "delete");
        session.OnError(old);
        Assert.Single(outcomes);
        Assert.False(session.IsCurrent(old));

        var current = session.Begin();
        Assert.NotEqual(old, current);
        Assert.True(session.IsCurrent(current));
    }

    [Fact]
    public void Callbacks_from_a_superseded_session_cannot_complete_the_new_one()
    {
        var (session, clock, outcomes) = New();
        var first = session.Begin();
        var second = session.Begin();                        // a new press cancels the first session
        Assert.Equal(PushToTalkReason.Cancelled, outcomes[0].Reason);
        session.OnFinal(first, "stale words");
        Assert.Single(outcomes);                                     // the stale callback produced nothing
        Assert.Single(outcomes);                                     // the stale callback produced nothing
        Assert.True(session.IsMicrophoneOpen);              // the new session is unaffected
        session.OnFinal(second, "fresh words");
        Assert.Single(outcomes);                                     // held: kept until release
        session.Release();
        Assert.Equal("fresh words", outcomes[^1].Transcript);
        Assert.Equal(second, outcomes[^1].SessionId);
    }

    [Fact]
    public void A_recogniser_error_ends_the_session_once()
    {
        var (session, _, outcomes) = New();
        var id = session.Begin();
        session.OnError(id);
        session.OnError(id);                                 // duplicate error callback
        session.OnFinal(id, "late");
        var o = Assert.Single(outcomes);
        Assert.Equal(PushToTalkReason.NothingHeard, o.Reason);
    }

    [Fact]
    public void Unexpected_callbacks_while_idle_are_ignored()
    {
        var (session, _, outcomes) = New();
        session.OnFinal(99, "nobody is listening");
        session.OnPartial(99, "x");
        session.OnError(99);
        session.Release();
        session.Tick();
        Assert.Empty(outcomes);
        Assert.Equal(PushToTalkState.Idle, session.State);
    }

    [Fact]
    public void Lifecycle_pause_cancels_the_open_session()
    {
        var (session, _, outcomes) = New();
        session.Begin();
        Assert.True(session.IsMicrophoneOpen);
        session.Cancel();                                    // called from ON_PAUSE / window closing / Dispose
        Assert.False(session.IsMicrophoneOpen);
        Assert.Equal(PushToTalkReason.Cancelled, Assert.Single(outcomes).Reason);
    }

    [Fact]
    public void A_final_transcript_arriving_while_still_held_is_kept_and_release_completes_immediately()
    {
        var (session, _, outcomes) = New();
        var id = session.Begin();
        session.OnFinal(id, "first");
        session.OnFinal(id, "second");                       // latest final wins while held
        Assert.Empty(outcomes);
        session.Release();
        var o = Assert.Single(outcomes);
        Assert.Equal("second", o.Transcript);
        Assert.True(o.IsFinalTranscript);
    }

    [Fact]
    public void Blank_and_partial_noise_never_count_as_speech()
    {
        var (session, clock, outcomes) = New();
        var id = session.Begin();
        session.OnPartial(id, "   ");
        session.OnFinal(id, "");
        Assert.Equal(PushToTalkReason.NothingHeard, Assert.Single(outcomes).Reason);
    }

    [Fact]
    public void Racing_release_callbacks_and_ticks_complete_a_session_exactly_once()
    {
        // UI thread (release), recogniser thread (final) and the timer (tick) can all
        // try to finish the same session; whichever wins, the outcome is raised once.
        for (var round = 0; round < 300; round++)
        {
            var (session, clock, outcomes) = New(finalizeMs: 0);
            var id = session.Begin();
            session.OnPartial(id, "race");
            session.Release();
            clock.Ms = 10;                                   // finalising window over: Tick and OnFinal both qualify
            var start = new ManualResetEventSlim(false);
            var threads = Enumerable.Range(0, 8).Select(_ => new Thread(() =>
            {
                start.Wait();
                session.OnFinal(id, "final");
                session.Tick();
                session.OnError(id);
                session.Cancel();
            })).ToArray();
            foreach (var t in threads) t.Start();
            start.Set();
            foreach (var t in threads) t.Join();
            Assert.Single(outcomes);
            Assert.Equal(id, outcomes[0].SessionId);
            Assert.NotNull(outcomes[0].Transcript);
            Assert.Equal(PushToTalkState.Idle, session.State);
            Assert.False(session.IsMicrophoneOpen);
        }
    }

    [Fact]
    public void A_timed_out_session_rejects_the_callbacks_of_its_own_id()
    {
        var (session, clock, outcomes) = New(maxMs: 1000);
        var id = session.Begin();
        clock.Ms = 1001;
        session.Tick();
        Assert.Equal(PushToTalkReason.CaptureTimeout, Assert.Single(outcomes).Reason);
        session.OnFinal(id, "said after the time limit");  // the recogniser may still deliver this
        Assert.Single(outcomes);
    }
}
