# Tobi Assistant 0.3.0 release notes — TA-MASTER-004 P1 and the Windows interface corrections

**Date:** 2 January 2027 · **Tag:** v0.3.0 · **Status: PRE-RELEASE (test
candidate)** — nothing in this release has been tried on a physical device
with a microphone, keyboard, screen reader or refreshable Braille display
yet. Every manual acceptance row remains open. The previous releases
(v0.1.0–v0.2.1) are untouched.

Signing key, application id and database schema (v3) are unchanged — v0.3.0
**updates installed 0.1.x–0.2.1 versions in place** with all documents,
bookmarks, reading history and settings intact (Android `versionCode` 7).

## What is new

### 1. Windows interface corrections (from the reported screenshots)

- **Date pickers.** A dedicated, accessible date field: text and the "Select
  a date" placeholder never wrap, the calendar button fills the field height
  at its right edge, all six fields share one size. The *imported*, *last
  opened* and *actually read* filters live in their own row under the other
  filters and each complete range wraps to the next line as a whole. Both
  end dates are inclusive. A reversed range is never applied silently: both
  fields are marked "Invalid date range" and the message is announced.
- **Collapsible navigation.** Expanded, compact and hidden states
  (**Navigation** button or Ctrl+B; Ctrl+Shift+B expands), remembered
  between starts, announced, with the content area taking the released
  width. Hidden navigation cannot trap keyboard focus.
- **Collapsible reader controls and distraction-free reading.** The playback
  panel (Ctrl+Shift+P) and the Original view page/zoom controls (Ctrl+Shift+O)
  collapse independently; a compact play/pause, stop and an expand button
  always remain. Distraction-free reading (More menu or Ctrl+Shift+D; Esc
  leaves) shows only the text and the play controls. Reading position,
  highlighting and speech are untouched when panels collapse.
- **The Original view follows the reading.** With Follow reading on it shows
  the page being read (the reported "page 1 while reading page 2" state can
  no longer occur). Manual browsing is clearly distinguished ("Viewing page
  1 of 2 — reading is on page 2") with a *Return to reading page* button.
  Pages open fitted to the view width instead of behind a horizontal
  scrollbar.
- **Small windows, display scaling and font size.** The window fits a
  1080p display at 200 % scaling (minimum 940 × 480); the Documents page
  scrolls as a whole on a short window instead of shrinking the list below
  one row; the Font scale setting now reaches every text, the date fields
  and the navigation width (it was previously saved but never applied).

Details, the renders and their limits: `docs/WINDOWS-UI-CORRECTIONS.md`.

### 2. Tobi Screen — strengthening the screen reader (TA-MASTER-004 P1)

Both platforms: a **review cursor** (word and character on Android; word,
character, line and paragraph on Windows — reading without moving the
caret), **table navigation** (cell, row, column with "row r of N, column c
of M" announcements), **customizable gestures / hotkeys** with reserved
emergency actions that can never be re-bound, and **notification
announcements** (opt-in, with private and duplicate notifications filtered).

Windows additionally: a **controls list** of the current window, an
**open-windows list with switching**, **foreground application
announcements**, a **notification-area recovery menu**, **keep running when
the window is closed**, and a selectable **start-up** behaviour.

Android additionally: a **two-step stop gesture** that can never be disabled
and leaves TalkBack untouched.

Landmark navigation is **not** available on either platform (no adapter maps
landmark regions); see `docs/SCREEN-READER-EVALUATION.md` §10.

## Verification (automated)

| | Result |
| --- | --- |
| .NET core unit tests | **236 passed, 1 skipped** (the liblouis adapter skips itself when liblouis is not built) — +31 since 0.2.1: review cursor, table navigation, gesture bindings, notification policy, window list, date ranges, page following, sidebar states |
| Android JVM unit tests | **180 passed, 0 failed** — the same suites as Kotlin twins |
| Android lint | **0 errors** (65 warnings / 5 information — unchanged baseline) |
| Windows build (cross-built from Linux; built again by CI on Windows) | **0 warnings, 0 errors** |
| Windows UI regression renders (new, runs in CI on a Windows 11 runner) | **238 checks passed, 0 failed**, 30 renders — real WPF layout, offscreen, software renderer |
| Manual acceptance | **NOT PERFORMED** — rows V1–V17, W1–W30, R1–R20, A1–A11 |

## Assets

| Asset | SHA-256 |
| --- | --- |
| `Tobi-Assistant-0.3.0-Setup.exe` | `5ca5ff5acbddc3b5585dfecc71b1b6f4b66a64ecb3572102e237cd1e46487abd` |
| `Tobi-Assistant-0.3.0-Portable-win-x64.zip` | `fc57f79cb46cc36107a6b0483a57a29d9924fa2e5141c5a37c6984406ac711b9` |
| `Tobi-Assistant-0.3.0-android.apk` | `e31a0617646aad24c2eda51071d5c35a08386d2b9200559c4e76d09eddd72b5e` |
| `Tobi-Assistant-windows-ui-screenshots.zip` | `035ceec844f8ce83ac5d0f67fc631d5619a8cc82a694188aa9daefc594fc4d19` |

Every file was downloaded again after publishing and matched these hashes
(also in `SHA256SUMS-0.3.0.txt` and `docs/COMPLETION-REPORT-TA-MASTER-004.md` §7).

## Known limitations

- The Windows interface corrections are verified by offscreen renders, not
  by an interactive session: no keyboard, mouse, Narrator/NVDA/JAWS or audio
  device was involved, and display scaling was tested as layout and pixel
  density only (`docs/KNOWN-LIMITATIONS.md` #40–#44).
- The screen-reader extensions are unit-tested on both cores and compile
  against the real platform APIs, but none has been run with TalkBack,
  Narrator, NVDA or JAWS (`docs/KNOWN-LIMITATIONS.md` #36).
- Everything in this release is a test candidate: no blind user has tried
  it, and no microphone, screen-reader or Braille-display session has been
  run on hardware.
