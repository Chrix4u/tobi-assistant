# Completion report — TA-MASTER-004 (as of 2 January 2027)

For the chief architect: what was actually implemented under TA-MASTER-004,
how it was verified, where it was pushed, and what is **not** done. Every
statement below is backed by code, a test, a build log or a commit in this
repository. Status words are used strictly: **implemented and unit-tested**
never means **verified on hardware**.

## 0. Release

**v0.3.0 — pre-release test candidate** (tag `v0.3.0`)
(tag `v0.3.0`): https://github.com/Chrix4u/tobi-assistant/releases/tag/v0.3.0
— the TA-MASTER-004 P1 screen-reader extensions and the Windows interface
corrections. Four assets, every one downloaded again and hash-verified after
publishing (§7).

**v0.2.1 — corrected pre-release test candidate** at commit `04a467d`
(tag `v0.2.1`): https://github.com/Chrix4u/tobi-assistant/releases/tag/v0.2.1
— corrects the seven P0 findings of the independent review against v0.2.0.
Five assets, every one downloaded again and hash-verified after publishing:

| Asset | SHA-256 |
| --- | --- |
| `Tobi-Assistant-0.2.1-android.apk` (versionCode 6, official key `d829c849…bac4`) | `0fccdb9ccf4a3e1225b48f98a6510ab45456d0b905b1a35f82f27409ff7eeb82` |
| `Tobi-Assistant-0.2.1-Portable-win-x64.zip` (CI build) | `63dac6a6ca576f0f7ad69ace8de572e6b2f5aaef9c3298711a873588d771d4f3` |
| `Tobi-Assistant-0.2.1-Setup.exe` (CI build) | `f7481ac8393720f5a06fbe20bada8e8ebaa27062acd52e487c6ffa89a1d5ac48` |

All GitHub Actions workflows (Windows, Android, Security scanning) passed for
the tag. Previous releases v0.1.0–v0.2.0 are untouched (v0.2.0 re-checked
after publishing: still a pre-release with its five original assets).

## 1. Summary by priority

| Priority | Directive | Status |
| --- | --- | --- |
| **P0** | Correct the independent review findings (7 items) | **Implemented, unit-tested on both platforms, published as v0.2.1 (test candidate).** Not yet exercised with a microphone or screen reader on hardware. |
| P1 | Strengthen the system-wide screen reader (review cursor, notifications, startup behaviour, gestures, browser/Office navigation…) | **Implemented, unit-tested on both platforms, published in v0.3.0 (test candidate); not run on hardware.** Details: `docs/SCREEN-READER-EVALUATION.md` §10. Landmarks are not mapped (no adapter API). |
| — | Windows interface corrections (date pickers, collapsible navigation, collapsible reader controls and distraction-free reading, Original view following the reading page, responsive layout) | **Implemented, verified by 238 offscreen render checks on a Windows 11 runner, published in v0.3.0 (test candidate); no interactive session yet.** Details: `docs/WINDOWS-UI-CORRECTIONS.md`. |
| P2 | Complete Braille (liblouis strategy, Grade 2, math, Braille-to-text, displays, BRF/PEF validation, Ghanaian tables) | **Not started.** Needs the owner's licence decision on bundling liblouis (LGPL-2.1+) before any distribution — no third-party component was added. |
| P3 | Tobi Vision / Accessibility Lens | **Not started.** Needs an on-device model decision; external AI would be optional and specifically authorised. |
| P4 | Tobi AI and Tobi Learn | **Not started.** |
| P5 | Tobi Work and Connect | **Not started.** |
| P6 | Tobi Navigate and Education Edition | **Not started.** |
| P7 | Platform expansion (macOS / iOS) | **Not started.** `docs/PLATFORM-EXPANSION.md` holds the architecture only; no code. |

The directive's closing "Verification and delivery" section arrived truncated in
this session; the standing TA-MASTER-003 rules were applied (commit and push
each completed milestone, honest status, no mock interfaces or documentation
substituted for running code, never describe untested capabilities as
production-ready).

## 2. P0 — what was corrected (all in shared core + both adapters)

| # | Finding | Correction | Tests (.NET / Kotlin) |
| --- | --- | --- | --- |
| P0-1 | Releasing the talk button did not end microphone capture (Android `stopListening()` was empty; Windows only changed a flag) | New shared `PushToTalkSession` state machine: open → finalizing → idle. Release calls the platform stop at once (`SpeechRecognizer.stopListening()` / `RecognizeAsyncCancel()` + `SetInputToNull()`); 2.5 s finalising window; **30 s capture limit** closes the microphone itself; cancel on new press / leaving the reader / `ON_PAUSE`/`ON_STOP` / window closing / disposal; every recogniser callback tagged with its session id so stale callbacks are ignored; thread-safe, completes exactly once. Android no longer opens the microphone after the permission dialog without a hold. | 12 / 12 (incl. 300-round × 8-thread race) |
| P0-2 | Confirmation expiry counted commands instead of time | `ConfirmationGate` uses a monotonic clock (`Stopwatch` / `System.nanoTime`): 30 s, independent of how many utterances were spoken. A late yes is told the confirmation expired. | 14 / 15 (engine suite) |
| P0-3 | Destructive confirmations were not bound to the resource; bulk deletion by voice | `VoiceContext` carries the open document id; a pending `DeleteDocument` is bound to it (`TargetId`); opening/closing a document withdraws it (`SetContext`/`invalidateConfirmation`); executors run a delete only when `IsConfirmationValidFor(intent, currentContext)`. Only a **clean** yes/no counts. **`DeleteAllData` is understood but refused** on both platforms; the executors refuse it too. Help text no longer lists it. | same suite |
| P0-4 | Windows protected-field handling could reuse stale focus information | `ProtectedFieldPolicy` + `FocusGuard` (shared core). Password status is read first and alone; unreadable ⇒ treated as protected, nothing else fetched. A failed focus event fails closed. **Every keystroke re-probes the focused control**; echo only when probe and guard agree on the same unprotected control; caret text only for the focused unprotected control, re-established per event; status re-read after a value. Echo moved off the keyboard hook thread (1 s staleness drop). | 6 / 8 (+ existing formatter tests) |
| P0-5 | "Offline" recognition on Android was a preference flag | Controller uses only `createOnDeviceSpeechRecognizer` (API 31+, verified with `isOnDeviceRecognitionAvailable`); no network recogniser, no `EXTRA_PREFER_OFFLINE`; clear unavailable state otherwise; missing offline model reported. | Build + strings; behaviour needs a device (row V16) |
| P0-6 | Test cancellation, delayed confirmation, focus races, backgrounding, unexpected callbacks | Covered by the suites above (lifecycle cancel, superseded sessions, late/duplicate/idle callbacks, capture timeout, delayed yes, context change, stale focus events, concurrent completion). | 205 .NET passed / 1 skipped; 149 JVM passed |
| P0-7 | Publish v0.2.1 as a corrected test candidate without altering previous releases | Done — see §0. v0.2.0 and earlier untouched. | assets downloaded and hashed after publishing |

## 3. Verification (numbers from the actual runs — `docs/TEST-RESULTS.md`)

| Check | Result |
| --- | --- |
| .NET core unit tests | **205 passed, 1 skipped** (liblouis adapter skips itself; +35 since 0.2.0) |
| Android JVM unit tests | **149/149** (+28 since 0.2.0) |
| Android lint | **0 errors**; 65 warnings / 5 information (baseline unchanged) |
| Android release APK | built with the official key: versionCode 6, `0.2.1`, cert `d829c849…bac4`, permissions CAMERA + RECORD_AUDIO |
| Windows build (cross-built from Linux) | **0 warnings, 0 errors** |
| Manual acceptance (microphone, recogniser, keyboard hook, focus) | **NOT PERFORMED** |

## 4. What is NOT done (no placeholders shipped)

- No P2–P7 functionality has been implemented. Nothing in the repository
  claims otherwise (`docs/CAPABILITY-MATRIX.md`).
- Voice bulk deletion is **disabled**, not verified — it stays disabled until
  the complete confirmation mechanism has been exercised on hardware.
- No microphone, recogniser, keyboard-hook or focus path has been run on a
  real Windows PC or Android phone. All of it is a test candidate.
- Liblouis is still not bundled; no licence decision was taken on the owner's
  behalf.

## 5. Open acceptance gates (owner's device runs)

| Rows | Where |
| --- | --- |
| V1–V17 (push-to-talk release, limits, cancel, binding, bulk deletion refused, on-device-only availability) | `docs/VOICE-COMMANDS.md` §5 |
| W12–W15 (fail-closed echo, unreadable focus, hide-password toggle, fast typing) | `docs/SCREEN-READER-EVALUATION.md` §9 |
| R1–R20 (review cursor, tables, notifications, windows list, background operation, gestures, two-step stop) | `docs/SCREEN-READER-EVALUATION.md` §10 |
| W21–W30 (date fields with a screen reader, navigation states and focus, reader panels, Original view following, display scaling and font size) | `docs/SCREEN-READER-EVALUATION.md` §11 |
| All earlier rows (W1–W11, A1–A11, B/V/F/M, §1C) | unchanged, still open |

## 6. Documents added or revised

`docs/RELEASE-NOTES-0.2.1.md` (new), `docs/VOICE-COMMANDS.md` (revised),
`docs/SCREEN-READER-EVALUATION.md` §9 (new), `docs/TEST-RESULTS.md`,
`docs/CAPABILITY-MATRIX.md`, `docs/KNOWN-LIMITATIONS.md` #35,
`docs/USER-GUIDE.md` (Tobi Voice section), this report.

For v0.3.0: `docs/RELEASE-NOTES-0.3.0.md`, `docs/WINDOWS-UI-CORRECTIONS.md`
and `docs/WINDOWS-UI-RENDERS-REPORT.md` (new, with twelve renders under
`docs/images/windows-ui/`), `docs/SCREEN-READER-EVALUATION.md` §10–§11,
`docs/TEST-RESULTS.md`, `docs/CAPABILITY-MATRIX.md`, `docs/KNOWN-LIMITATIONS.md`
#36 and #40–#44 (the former duplicate numbering 35–37 under "Document formats"
was corrected to 37–39), `docs/USER-GUIDE.md` ("New in 0.3.0"), this report.

## 7. v0.3.0 — assets and hashes

Published as a **pre-release** from tag `v0.3.0`; the Windows installer and
portable zip were built by `Windows CI`, the APK locally with the official
key (signer `d829c849…bac4`, versionCode 7), the renders by the
`Windows UI regression renders` job. Every file was downloaded again after
publishing and matched:

| Asset | SHA-256 |
| --- | --- |
| `Tobi-Assistant-0.3.0-Setup.exe` (61 271 266 B) | `5ca5ff5acbddc3b5585dfecc71b1b6f4b66a64ecb3572102e237cd1e46487abd` |
| `Tobi-Assistant-0.3.0-Portable-win-x64.zip` (84 124 536 B) | `fc57f79cb46cc36107a6b0483a57a29d9924fa2e5141c5a37c6984406ac711b9` |
| `Tobi-Assistant-0.3.0-android.apk` (58 781 607 B) | `e31a0617646aad24c2eda51071d5c35a08386d2b9200559c4e76d09eddd72b5e` |
| `Tobi-Assistant-windows-ui-screenshots.zip` (30 renders + report) | `035ceec844f8ce83ac5d0f67fc631d5619a8cc82a694188aa9daefc594fc4d19` |
| `SHA256SUMS-0.3.0.txt` | the four lines above |

All GitHub Actions workflows (Windows, Android, Security scanning) passed for
the tag. Previous releases v0.1.0–v0.2.1 are untouched (v0.2.1 re-listed after
publishing: still a pre-release with its five original assets).
