# Tobi Assistant 0.2.1 release notes — TA-MASTER-004 P0 corrective release

**Date:** 2 January 2027 · **Tag:** v0.2.1 · **Status: CORRECTED TEST CANDIDATE
(pre-release)** — this release corrects the independent review's P0 findings
against v0.2.0. Every correction is implemented in the shared core, unit-tested
on both platforms and builds cleanly; **none of it has been exercised with a
real microphone, keyboard or screen reader yet** — the manual rows V1–V17
(`docs/VOICE-COMMANDS.md` §5) and W12–W15 (`docs/SCREEN-READER-EVALUATION.md`
§9) remain open. The previous releases (v0.1.0–v0.2.0) are untouched.

Signing key, application id and database schema (v3) are unchanged — v0.2.1
**updates installed 0.1.x/0.2.0 versions in place** with all documents,
bookmarks, reading history and settings intact (Android `versionCode` 6).

## What was corrected

### 1. Releasing the talk button now ends microphone capture (both platforms)
In v0.2.0 the Android `stopListening()` was an empty method and the Windows
`StopListening()` only changed a flag; the recogniser kept the microphone open
until it decided speech had ended. Both adapters are now driven by one shared
push-to-talk state machine (`PushToTalkSession`, C# and Kotlin):

- **Release ends capture at once** — Android `SpeechRecognizer.stopListening()`,
  Windows `RecognizeAsyncCancel()` followed by releasing the audio input. Only a
  2.5 s finalising window remains for a final transcript already in flight;
  otherwise Tobi uses the last interim transcript or says "Nothing was heard".
- **30-second limit:** a button that is never released (or a stuck F9 key)
  cannot keep the microphone open; Tobi closes it itself.
- **Cancellation and lifecycle:** a new press, leaving the reader, sending the
  app to the background (Android `ON_PAUSE`/`ON_STOP`) or closing the window
  (Windows) cancels the open utterance; a cancelled utterance never runs.
- **Stale-callback protection:** every recogniser callback is tagged with the
  session it belongs to; a late result from a cancelled or superseded session
  is ignored. The session is thread-safe and completes exactly once.
- Android: after the microphone-permission dialog Tobi no longer opens the
  microphone without a hold.

### 2. Confirmations expire by elapsed time, not by a count of commands
A pending destructive confirmation now expires after **30 seconds on a monotonic
clock** on both platforms (v0.2.0 expired it after 30 further commands, so a
quiet user could have had a confirmation pending indefinitely). A late "yes" is
answered "The confirmation expired before you answered, so nothing was done."

### 3. Destructive confirmations are bound to exactly what was asked
- "Delete this document" is bound to the **document id that was open when it
  was spoken**. If another document (or no document) is open when "yes"
  arrives, nothing is deleted; Tobi says "The open document changed, so the
  confirmation was cancelled. Nothing was done." Opening or closing a document
  withdraws the pending confirmation immediately.
- Only a **clean** answer counts: "yes", "yes please", "confirm", "confirmed",
  "do it" confirm; anything starting with "no" or "cancel" declines. "Yes,
  delete the other document" or "yes, but first read the page" are neither.
- The executors re-check the engine's decision against the document that is
  open *now* before deleting (defence in depth).
- **Deleting everything by voice is disabled** ("delete everything / all my
  documents / all data / erase everything" are understood and refused with a
  pointer to Settings → Privacy). It stays disabled until the complete
  confirmation mechanism has been verified on hardware. Bulk deletion remains
  available in Settings on both platforms.

### 4. Windows screen reader fails closed on protected fields
- A control whose password status **cannot be read** is treated as a password
  field: nothing is fetched — not even its label — and it is announced as
  "protected element".
- A failed focus event no longer leaves the previous control's status in force:
  keyboard echo and caret-reading stay off until a focus observation proves the
  focused control unprotected.
- **Every keystroke re-checks the control that has focus at that moment**
  before anything is echoed; the half-typed word is discarded whenever echo is
  refused. Caret/selection text is only read for the focused, unprotected
  control, re-established on each event (covers "hide password" toggles), and
  the password status is read again after a value is fetched.
- Echo now runs on its own thread so a slow application cannot make Windows
  remove the keyboard hook; keystrokes that waited more than a second are
  dropped, never replayed.

### 5. Android Tobi Voice uses verified on-device recognition only
v0.2.0 passed an "prefer offline" hint to whatever recogniser the phone
offered — a preference flag, not proof of local processing. Tobi now uses only
the **on-device** recogniser (`createOnDeviceSpeechRecognizer`, Android 12 /
API 31 and later, verified at runtime with `isOnDeviceRecognitionAvailable`).
On any other phone Tobi Voice reports a clear unavailable state and does not
listen; there is no network recogniser and the app still has no internet
permission. A missing offline speech model for the current language is reported.

## Verification (automated)

| | Result |
| --- | --- |
| .NET core unit tests | **205 passed, 1 skipped** (the liblouis adapter skips itself when liblouis is not built) — +35: push-to-talk session (incl. a 300-round × 8-thread race test), clock-based expiry, bound confirmations, clean-yes rules, bulk deletion disabled, fail-closed policy and focus guard |
| Android JVM unit tests | **149 passed, 0 failed** — +28: the same session, confirmation and policy suites as Kotlin twins |
| Android lint | **0 errors** (65 warnings / 5 information — unchanged from the 0.1.3–0.2.0 baseline) |
| Windows build (cross-built from Linux) | **0 warnings, 0 errors** |
| Manual acceptance | **NOT PERFORMED** — needs a Windows PC with a microphone, an Android 12+ phone with the offline speech model, and a keyboard; rows V1–V17 and W12–W15 |

## Known limitations

- Whether Windows delivers a final recognised result after the cancel depends
  on the installed recogniser; if it does not, Tobi falls back to the last
  interim hypothesis heard while the button was held. Either way the
  microphone is closed on release.
- Android Tobi Voice needs Android 12+ and a device that reports on-device
  recognition; nothing is claimed for other devices.
- Everything in this release is a test candidate: no blind user has tried it,
  and no microphone or screen-reader session has been run on hardware.
