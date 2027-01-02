# Tobi Assistant 0.2.0 release notes — TA-MASTER-003 milestones A–D

**Date:** 2 January 2027 · **Tag:** v0.2.0 · **Status: TEST CANDIDATE
(pre-release)** — none of the new modules has been run on a physical device or
by a blind user yet. Everything below is implemented, unit-tested on both
platforms and builds cleanly; the manual acceptance rows listed at the end are
open.

Signing key, application id and database schema (v3) are unchanged — v0.2.0
**updates installed 0.1.x versions in place** with all documents, bookmarks,
reading history and settings intact (Android `versionCode` 5).

## New in 0.2.0

### Tobi Screen — screen reader (TA-002 Windows, TA-003 Android)
- Windows: reads the focused control everywhere in Windows (UI Automation),
  announces windows, navigates by heading / link / form control, reads the
  whole window, configurable `Ctrl+Alt+…` shortcuts (conflicts are spoken),
  optional typing feedback (off by default), emergency mute and stop chords.
  Off until you enable it in Settings.
- Android: an AccessibilityService ("Tobi Screen") with touch exploration,
  swipe navigation by heading / item / link, read-all, stop and mute gestures.
  You enable it only in Android's accessibility settings; TalkBack is never
  disabled.
- Never speaks passwords, never records keystrokes, takes no screenshots.
- Honest status: a **test candidate**, not a JAWS or TalkBack replacement.

### Braille (TA-004, TA-005)
- Built-in translator: Unified English Braille Grade 1 (text → Braille and
  back) and 8-dot computer Braille; verified cell-for-cell against the liblouis
  reference on 107 strings.
- Braille editor with six-key input (Windows: F D S J K L + A, ;) and a
  six-dot on-screen keyboard (Android); five-lesson learning module.
- BRF and PEF export; "Convert all my documents" on Windows; a simulated
  20-cell display (no physical display supported yet).
- Contracted Grade 2 and math Braille need liblouis, which is not bundled
  (licence decision); Ghanaian letters ɛ/ɔ are reported, never invented.

### Tobi Voice (TA-006)
- Hold-to-talk voice commands (27): reading control, pages ("page three"),
  search, navigation, speech speed, help. Deleting needs a spoken "yes" after
  Tobi asks; instructions inside documents are never commands; Tobi pauses its
  own voice while listening. Nothing is recorded; no network.
- Android now requests the microphone permission (only when you first hold the
  talk button).

### More document formats (TA-008)
- Word (.docx), Excel (.xlsx), PowerPoint (.pptx), HTML, EPUB and plain text
  can be opened on both platforms; headings, list items and table rows are
  announced as such. Legacy .doc/.xls/.ppt, comments and DRM e-books are not
  read yet.

### Access (TA-011)
- Android Magnifier: 1×–5× zoom slider, invert colours, grayscale, torch.

## Verified in the build environment
- .NET 170 tests passed (1 skipped: the optional liblouis adapter when liblouis
  is absent — it was run for real here), Android 121/121, lint at the 0.1.3
  baseline, Windows build 0 warnings, APK signed with the official key
  (certificate unchanged since 0.1.0).
- See `docs/TEST-RESULTS.md` for the actual numbers and `docs/CAPABILITY-MATRIX.md`
  for module status.

## Still open — the owner's device runs
- Tobi Screen: W1–W11, A1–A11 (`ACCESSIBILITY-TESTING-REPORT.md` §1D)
- Braille B1–B8, Voice V1–V8, Formats F1–F4, Magnifier M1–M3
- TA-001B rows from 0.1.3 remain open as well
