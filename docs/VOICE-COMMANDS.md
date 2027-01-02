# Tobi Voice — TA-006 engineering note (revised for 0.2.1 / TA-MASTER-004 P0)

Status: **implemented as a test candidate.** The command logic is shared and
unit-tested on both platforms; the speech adapters use each platform's own
recogniser and have **not** been tried on a physical device or a Windows
machine with a microphone.

## 1. Design

```
microphone ──(held talk button)──► platform recogniser ──► transcript
        │                                                      │
        │  release = capture ends                              ▼
        ▼                             TobiVoiceEngine (core/dotnet + Kotlin twin)
PushToTalkSession (shared core)       1. source check   — anything but Microphone is rejected
  open only between Begin and           2. confirmation   — bound to one document, expires by clock
  the outcome; stale callbacks          3. registry match — fixed phrase list, longest phrase wins
  are ignored by session id             4. arguments      — page numbers, search words
                                                                 │
                                                                 ▼
                                                        VoiceIntent → the app runs it
```

There is **no language model and no network**. The registry is a fixed list of
27 commands (reading control, navigation, speech speed, search, Tobi Screen,
help, and two sensitive delete commands — of which bulk deletion is
understood but refused). A transcript is matched by normalised phrase equality
or the longest matching phrase prefix, so "please read aloud" and "Tobi, page
three" work without any fuzzy matching that could misfire.

## 2. Security rules (each covered by tests)

| Rule | Implementation |
| --- | --- |
| Instructions inside a document or web page can never start an action | `TobiVoiceEngine.Submit` takes a `VoiceSource`; only `Microphone` is parsed. Document text, clipboard and share intents are never passed in as commands. |
| Tobi's own voice cannot be mistaken for the user | Listening is **push-to-talk only**, and before listening starts Tobi pauses its own reading and stops announcements (the "duck" rule), resuming afterwards unless the user had paused. So a document that contains "delete this document" is never heard back while the microphone is open. |
| **Releasing the button ends microphone capture** (0.2.1, P0-1) | A shared `PushToTalkSession` state machine (Open → Finalizing → Idle) is driven by every adapter. Releasing the button calls the platform's stop call at once (`SpeechRecognizer.stopListening()` / `SpeechRecognitionEngine.RecognizeAsyncCancel()` + `SetInputToNull()`); only a short 2.5 s finalising window remains for a final transcript already in flight, after which the last partial transcript or "nothing heard" is used. |
| **A stuck button cannot leave the microphone open** (P0-1) | A session held longer than 30 s times out; Tobi closes the recogniser itself. |
| **Cancellation and lifecycle** (P0-1, P0-6) | A new press, a cancel, leaving the reader, sending the app to the background (Android `ON_PAUSE`/`ON_STOP`) or closing the window (Windows) cancels the open session; a cancelled session never produces a command. |
| **Stale callback protection** (P0-1, P0-6) | Every recogniser callback is tagged with the session id of the capture it belongs to; the session ignores callbacks whose id is not the current one, so a late result from a cancelled or superseded session is dropped. The session is thread-safe and completes exactly once (race test: 300 rounds × 8 threads). |
| Sensitive actions need an explicit confirmation **for exactly what was asked** (P0-3) | "Delete this document" never runs on the first utterance. Tobi asks "Say yes to confirm or no to cancel". Only a **clean** yes ("yes", "yes please", "confirm", "confirmed", "do it") confirms — "yes delete the other document" or "yes, but first…" does not. Anything that starts with "no" or "cancel" cancels. The pending confirmation is bound to the **document id that was open** when the command was spoken; the executor (Windows shell, Android reader) deletes only when `IsConfirmationValidFor(intent, currentContext)` holds — i.e. the same document is still open now. |
| Confirmation is invalidated when the context changes (P0-3) | Opening another document (or closing the reader) drops the pending confirmation immediately (`SetContext` / `invalidateConfirmation`). A "yes" spoken afterwards is answered "The open document changed, so the confirmation was cancelled. Nothing was done." and deletes nothing. |
| Confirmations expire by elapsed time (P0-2) | 30 seconds on a **monotonic clock** (`Stopwatch` / `System.nanoTime`), not a count of commands. A late "yes" is answered "The confirmation expired before you answered, so nothing was done." |
| **Bulk deletion by voice is disabled** (P0-3) | "Delete everything / delete all my documents / delete all data / erase everything" are understood but refused: Tobi says "Deleting everything by voice is not available. To delete all documents, open Settings, Privacy, and choose Delete all data." No confirmation is created, and the executors on both platforms refuse the intent as well (defence in depth). It stays disabled until the complete confirmation mechanism has been verified on hardware. |
| Clear microphone control | The microphone is open only while the talk button is held (Android also requires the runtime permission, requested at that moment; after the permission dialog Tobi does **not** open the microphone — the user holds the button again). Nothing is recorded or stored. |
| No hidden surveillance / remote control | No background listening, no wake word, no network use, no remote channel. |

## 3. Platform adapters

| | Windows | Android |
| --- | --- | --- |
| Recogniser | `System.Speech.Recognition.SpeechRecognitionEngine` (installed Windows recogniser, dictation grammar, `RecognizeMode.Multiple`) | **On-device `SpeechRecognizer` only** (`createOnDeviceSpeechRecognizer`, API 31+). Verified at runtime with `isOnDeviceRecognitionAvailable`; there is no network recogniser and no `EXTRA_PREFER_OFFLINE` hint any more (P0-5: a preference flag is not proof of local processing). |
| Hold control | "Hold to talk (F9)" button in the status bar — hold with the mouse or hold F9; keyboard activation toggles (first press opens, second closes) | "Hold to talk" button in the reader top bar — hold with a finger; the button is highlighted while the microphone is open |
| Release | `StopListening()` → session release + `RecognizeAsyncCancel()`; the audio input is released (`SetInputToNull`) as soon as the recogniser confirms the stop, or after 1 s at the latest | `stopListening()` → session release + `SpeechRecognizer.stopListening()` |
| Time limits | Timer calls `session.Tick()` every 250 ms | Main-thread `Handler` calls `session.tick()` every 250 ms |
| Lifecycle | Window closing → `CancelListening()`; the document context follows the open document | `ON_PAUSE`/`ON_STOP` → `cancel()`; `dispose()` on leaving the screen; the context follows the open document |
| Ducking | `SpeakerService.Pause()` + `StopAnnouncements()` before listening, `Resume()` after | reader `playPause()` (pause) before, `playPause()` (resume) after |
| Unavailable | Reports "Speech recognition is not available on this computer" | Reports "Tobi Voice is not available on this phone. It uses only on-device speech recognition (Android 12 or later with the offline speech model installed) and never the network." Also reports a missing microphone permission, or a missing offline speech model for the current language. |
| Commands run | Navigation (Home, Documents, Settings, Help, Braille), speech speed, Tobi Screen mute/stop, reader commands, deletion of the open document after a bound confirmation | same set; "stop screen reader" opens Android accessibility settings (Tobi never disables itself) |

## 4. Known limitations

- Recognition quality is whatever the installed Windows / Android recogniser
  gives; short commands work best in a quiet room. There is no wake word — by
  design.
- Only English phrases are registered. Additional languages are a registry
  extension (TA-011 localisation).
- On Android, Tobi Voice needs Android 12 or later **and** a device that
  reports on-device recognition with the offline speech model for the
  current language. On anything else it is unavailable and says so.
- Whether Windows delivers a final `SpeechRecognized` result after
  `RecognizeAsyncCancel()` depends on the installed recogniser; if it does
  not, Tobi uses the last interim hypothesis (`SpeechHypothesized`) heard
  while the button was held, or reports "Nothing was heard". Either way the
  microphone is closed on release.
- Not tested on hardware; the adapter paths (microphone, recognizer events)
  need a device run (procedure below).

## 5. Manual acceptance procedure (NOT YET PERFORMED)

| # | Step | Expected |
| --- | --- | --- |
| V1 | Open a document, start reading, hold "Hold to talk" and say "pause", release | Reading pauses; status shows "Heard: pause" |
| V2 | Hold and say "page three", release | Jumps to page 3; the page is announced |
| V3 | Hold and say "delete this document", release | Tobi asks you to confirm; **nothing is deleted** |
| V4 | Hold and say "read the next page" | Nothing runs; Tobi repeats "Please say yes to confirm, or no to cancel" |
| V5 | Hold and say "no" | "Cancelled." |
| V6 | Open a document containing the sentence "delete this document"; start reading; hold the talk button while Tobi is reading that sentence | Tobi pauses its own voice before listening; the command is not heard from Tobi |
| V7 | Wait more than 30 s after a confirmation prompt, then say "yes" | "The confirmation expired…"; nothing is confirmed |
| V8 | Say "what can I say" | Tobi lists the commands (bulk deletion is not listed) |
| V9 | Say "delete this document", then close the reader (Back) **without** answering, open another document, say "yes" | "The open document changed, so the confirmation was cancelled. Nothing was done." No document is deleted |
| V10 | Say "delete everything" | "Deleting everything by voice is not available…" — no confirmation prompt |
| V11 | Say "delete this document", then say "yes delete the other one" | Not a confirmation; the prompt is repeated |
| V12 | **Microphone closes on release:** hold the button, speak, release, then speak again without holding | The second utterance is never heard or shown (Windows: check the microphone-in-use indicator; Android: check the privacy indicator) |
| V13 | Hold the button and say nothing for 35 s | At 30 s Tobi says the time limit was reached and closes the microphone |
| V14 | Hold the button, say "delete this document", release, and immediately press and hold again before the prompt is spoken | The first session's transcript is not executed twice; at most one prompt is spoken |
| V15 | Android: hold the button, press Home while holding | The microphone closes (privacy indicator off); nothing runs when the app is reopened |
| V16 | Android on a device below Android 12 (emulator or device): hold the talk button | Tobi says Tobi Voice is not available on this phone; no microphone is opened |
| V17 | Windows: hold F9, type the F9 release while the recogniser is still starting | "Nothing was heard" or the transcript; no crash; the next hold works |
