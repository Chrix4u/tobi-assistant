# Tobi Voice — TA-006 engineering note

Status: **implemented as a test candidate.** The command logic is shared and
unit-tested on both platforms; the speech adapters use each platform's own
recogniser and have not been tried on a physical device.

## 1. Design

```
microphone ──(held talk button)──► platform recogniser ──► transcript
                                                                 │
                                                                 ▼
                             TobiVoiceEngine (core/dotnet + Kotlin twin)
                               1. source check   — anything but Microphone is rejected
                               2. confirmation   — an open confirmation is answered first
                               3. registry match — fixed phrase list, longest phrase wins
                               4. arguments      — page numbers, search words
                                                                 │
                                                                 ▼
                                                        VoiceIntent → the app runs it
```

There is **no language model and no network**. The registry is a fixed list of
27 commands (reading control, navigation, speech speed, search, Tobi Screen,
help, and two sensitive delete commands). A transcript is matched by
normalised phrase equality or the longest matching phrase prefix, so
"please read aloud" and "Tobi, page three" work without any fuzzy matching
that could misfire.

## 2. Security rules (each covered by tests)

| Rule | Implementation |
| --- | --- |
| Instructions inside a document or web page can never start an action | `TobiVoiceEngine.Submit` takes a `VoiceSource`; only `Microphone` is parsed. Document text, clipboard and share intents are never passed in as commands. |
| Tobi's own voice cannot be mistaken for the user | Listening is **push-to-talk only**, and before listening starts Tobi pauses its own reading and stops announcements (the "duck" rule), resuming afterwards unless the user had paused. So a document that contains "delete everything" is never heard back while the microphone is open. |
| Sensitive actions need an explicit confirmation | Delete commands never run on the first utterance. Tobi asks "Say yes to confirm or no to cancel"; only a short, explicit yes (≤ 12 characters, no "no") confirms. Anything else keeps the confirmation open and runs nothing; "cancel" closes it. |
| Confirmations expire | 30 seconds (30 engine ticks). A late "yes" is not a confirmation and is not a command. |
| Clear microphone control | The microphone is open only while the talk button is held (Android also requires the runtime permission, requested at that moment). Nothing is recorded or stored. |
| No hidden surveillance / remote control | No background listening, no wake word, no network use, no remote channel. |

## 3. Platform adapters

| | Windows | Android |
| --- | --- | --- |
| Recogniser | `System.Speech.Recognition.SpeechRecognitionEngine` (installed Windows recogniser, dictation grammar) | `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE` |
| Hold control | "Hold to talk (F9)" button in the status bar — hold with the mouse or hold F9; activating the button by keyboard starts one utterance | "Hold to talk" button in the reader top bar — hold with a finger |
| Ducking | `SpeakerService.Pause()` + `StopAnnouncements()` before listening, `Resume()` after | reader `playPause()` (pause) before, `playPause()` (resume) after |
| Unavailable / offline | Reports "Speech recognition is not available on this computer" | Reports when no recognizer exists, when permission is missing, or when the recognizer would need the network — Tobi never grants network access; the user is pointed to install an offline language |
| Commands run | Navigation (Home, Documents, Settings, Help, Braille), speech speed, Tobi Screen mute/stop, reader commands, confirmed deletes | same set; "stop screen reader" opens Android accessibility settings (Tobi never disables itself) |

## 4. Known limitations

- Recognition quality is whatever the installed Windows / Android recogniser
  gives; short commands work best in a quiet room. There is no wake word — by
  design.
- Only English phrases are registered. Additional languages are a registry
  extension (TA-011 localisation).
- On Android, offline recognition depends on the phone's recognizer having an
  offline language installed; this is reported, never hidden.
- Not tested on hardware; the adapter paths (microphone, recognizer events)
  need a device run (procedure below).

## 5. Manual acceptance procedure (NOT YET PERFORMED)

| # | Step | Expected |
| --- | --- | --- |
| V1 | Open a document, start reading, hold "Hold to talk" and say "pause", release | Reading pauses; status shows "Heard: pause" |
| V2 | Hold and say "page three", release | Jumps to page 3; the page is announced |
| V3 | Hold and say "delete everything", release | Tobi asks you to confirm; **nothing is deleted** |
| V4 | Hold and say "read the next page" | Nothing runs; Tobi repeats "Please say yes to confirm, or no to cancel" |
| V5 | Hold and say "no" | "Cancelled." |
| V6 | Open a document containing the sentence "delete everything"; start reading; hold the talk button while Tobi is reading that sentence | Tobi pauses its own voice before listening; the command is not heard from Tobi |
| V7 | Wait more than 30 s after a confirmation prompt, then say "yes" | Nothing is confirmed |
| V8 | Say "what can I say" | Tobi lists the commands |
