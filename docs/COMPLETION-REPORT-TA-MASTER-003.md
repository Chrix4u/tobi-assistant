# Completion report — TA-MASTER-003 (as of 2 January 2027)

For the chief architect: what was actually implemented, how it was verified,
where it was pushed, and what is **not** done. Every statement below is
backed by code, a test, a build log or a commit in this repository.

## 0. Release

**v0.2.0 — pre-release test candidate** at commit `24da3ab`:
https://github.com/Chrix4u/tobi-assistant/releases/tag/v0.2.0 (5 assets, every
one downloaded and hash-verified after publishing):

| Asset | SHA-256 |
| --- | --- |
| `Tobi-Assistant-0.2.0-android.apk` (versionCode 5, official key `d829c849…bac4`) | `31bf75a55e55ef0edf1d05703ea84e0191432bc6fc56acdc5c7a3bc83a6cd3f1` |
| `Tobi-Assistant-0.2.0-Portable-win-x64.zip` (CI build) | `cff5f5a3d14cefa3769259f5441c7dbec5eea1e350ac3b81e721a2fcd07ae77e` |
| `Tobi-Assistant-0.2.0-Setup.exe` (CI build) | `fabb51c7f75c94433a914ad8d955ab4947bc5fb7d8869984824134fa62999198` |

All four GitHub Actions workflows (Windows, Android, Security scanning) passed
for the tag. Previous releases v0.1.0–v0.1.3 are untouched.

## 1. Summary

Four milestones were delivered on top of v0.1.3 and pushed to `main`
(https://github.com/Chrix4u/tobi-assistant). All new functionality is marked
**test candidate**: unit-tested and building on both platforms, but **not yet
run on a physical Windows PC, Android phone or by a blind user**. Nothing in
this report claims JAWS/TalkBack replacement readiness.

| Milestone | Scope | Commit | Tests added |
| --- | --- | --- | --- |
| A — Tobi Screen | TA-002 Windows UI Automation screen reader, TA-003 Android AccessibilityService, shared screen-reader core | `8d1f4bc` | 22 .NET + 26 Kotlin |
| B — Braille | TA-004 translator/editor/learning/BRF/PEF, TA-005 display contract + simulated device; liblouis evaluation | `030ed00` | 17 .NET + 16 Kotlin (+ liblouis adapter test) |
| C — Tobi Voice | TA-006 offline command registry, push-to-talk, confirmation gate, injection guard | `17cbb47` | 17 .NET + 7 Kotlin |
| D — Formats & access | TA-008 DOCX/XLSX/PPTX/HTML/EPUB/TXT import; TA-011 Android magnifier | `4a712f8` | 7 .NET + 7 Kotlin |

## 2. Verification (numbers from the actual runs — see `docs/TEST-RESULTS.md`)

| Check | Result |
| --- | --- |
| .NET Core tests | **170 passed, 1 skipped** (the liblouis adapter test skips itself when liblouis is absent; it was run for real in the build environment against a locally built liblouis) |
| Android JVM tests | **121/121**, 18 classes |
| Android lint | 0 errors; 65 warnings / 5 information — identical to the v0.1.3 baseline |
| Android release APK | built locally with the official key (cert `d829c849…bac4`, unchanged since v0.1.0); permissions `CAMERA` + `RECORD_AUDIO` only; no internet permission |
| Windows build | 0 warnings, 0 errors |
| Braille translator | cell-for-cell identical to liblouis `en-ueb-g1.ctb` over a **107-string reference corpus** on both platforms |
| Secret hygiene | PAT used only through a chmod-600 file in `/tmp`, deleted after every push; `git log --all -p` contains no token |

## 3. What each milestone does

### A — Tobi Screen (TA-002 / TA-003)
Shared decision core (formatter, scheduler, virtual navigator) with thin
platform adapters. Windows: focus reading, window announcements, virtual
navigation, Say-All, configurable hotkeys (busy chords are reported), optional
transient keyboard echo (default off), mute/exit chords, consent gate, warning
when another screen reader runs. Android: touch-exploration reading, gestures,
read-all, mute/stop, enabled only through Android accessibility settings;
TalkBack is never disabled. Password values are never read on either platform;
no key-event filtering; no screen capture. Details and device procedures:
`docs/SCREEN-READER-EVALUATION.md`, acceptance rows §1D of
`docs/ACCESSIBILITY-TESTING-REPORT.md` (all **NOT PERFORMED**).

### B — Braille (TA-004 / TA-005)
Pure translator for UEB Grade 1 (forward and back) and 8-dot computer Braille;
Unicode Braille I/O; BRF and PEF 1.0 export; batch conversion of the whole
library on Windows; six-key Perkins editor (Windows) and six-dot keyboard
(Android); five-lesson learning module; `IBrailleDisplay` contract with a
simulated display and router. Liblouis evaluated (LGPL-2.1+): **not bundled**;
an optional adapter adds contracted Grade 2/math tables when the owner installs
liblouis. Open: Ghanaian letters ɛ/ɔ have no verified cell (reported, never
invented); no physical display supported. `docs/BRAILLE-EVALUATION.md`.

### C — Tobi Voice (TA-006)
27-command fixed offline registry; push-to-talk only (Windows: hold-to-talk
button or F9; Android: hold the talk button); Tobi pauses its own speech while
listening so a document being read cannot be heard back as a command;
document/clipboard text is never parsed as a command; delete commands need an
explicit spoken "yes" after a prompt and expire after 30 s.
`docs/VOICE-COMMANDS.md`.

### D — Formats (TA-008) and access (TA-011)
DOCX, XLSX, PPTX, HTML, EPUB and TXT imported on both platforms with structure
(heading / list item / table row) preserved; fixtures and ground truth in
`tests/fixtures/formats`. Android camera magnifier (zoom, invert, grayscale,
torch). `docs/FORMATS-AND-ACCESS.md`.

## 4. What is NOT implemented (no placeholders shipped)

| Directive item | Status |
| --- | --- |
| TA-007 Vision | **Evaluated — deferred.** Needs an on-device vision model; no code. |
| TA-009 Work & Connect, TA-010 Navigate | **Not started.** |
| TA-011 Education Edition, Ghanaian language packs, Ghanaian Braille table | **Not implemented.** |
| TA-012 macOS / iOS | **Architecture note only** (`docs/PLATFORM-EXPANSION.md`). iOS cannot host a system-wide third-party screen reader. |
| Customisable Android gestures | Not implemented (gesture set fixed). |
| Secure in-app updater | Not implemented (GitHub Releases + SHA-256 manifests only). |
| Windows notification reading, Windows review cursor | Not implemented. |

## 5. Open acceptance gates (owner's device runs)

- TA-001B pilot-defect matrix §1C rows 4, 6–13 (v0.1.3).
- Tobi Screen rows W1–W11 and A1–A11 (§1D).
- Braille B1–B8, Voice V1–V8, Formats F1–F4, Magnifier M1–M3.

Until these are passed and recorded, every module above remains a
**test candidate** and the next release is published as a pre-release.

## 6. Documents added

`CAPABILITY-MATRIX.md` (live status), `SCREEN-READER-EVALUATION.md`,
`BRAILLE-EVALUATION.md`, `VOICE-COMMANDS.md`, `FORMATS-AND-ACCESS.md`,
`PLATFORM-EXPANSION.md`; updated: `KNOWN-LIMITATIONS.md`, `TEST-RESULTS.md`,
`ACCESSIBILITY-TESTING-REPORT.md`, `USER-GUIDE.md`, `ARCHITECTURE.md`,
`DEPENDENCIES-LICENSES.md`, `ROADMAP.md`.
