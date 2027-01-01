# Tobi Assistant 0.1.2 release notes — TA-001A second correction round

**Date:** 2 January 2027 · **Tag:** v0.1.2
**Supersedes:** v0.1.1 (TA-001A corrections) · **Preserves:** v0.1.0 and v0.1.1 releases (not overwritten)

This release implements the second round of TA-001A corrections arising from
practical testing by the product owner and independent source review:
document-extraction correctness, the Android speech failure, synchronized
scrolling, the full UI/UX redesign, document search/history and a broad
reliability sweep. All 20 first-round corrections are preserved.

The application identifier and signing key are unchanged. Android
`versionCode` is 3, so 0.1.2 **updates installed 0.1.0/0.1.1 in place**; the
local database migrates v1 → v2 → v3 (or v2 → v3) preserving every document,
bookmark, reading position and reading-history entry. The Windows installer
keeps its AppId/UpgradeCode.

## §1 Document extraction and rendering

- **Layout-aware extraction replaces all fixed thresholds.** Native PDF text
  is now reconstructed by a shared `TextLayoutEngine` (C# core + exact Kotlin
  twin, both unit-tested with the same cases): pen-advance word gaps with an
  adaptive bimodal threshold, baseline row clustering, column detection from
  within-row gutters (with a table guard so tables stay row-major),
  paragraph/heading/list/page-number detection from per-page statistics.
  The old Windows extractor (fixed 2.5pt line tolerance, fixed 16pt paragraph
  gap, fixed 0.25× word-gap ratio) is gone.
- **Unreliable text layers are detected and repaired.** Replacement
  characters, private-use codepoints from broken font mappings, `cid:`
  markers, control-character soup, symbol soup and missing word spacing mark
  a page's layer unreliable; the page is then rendered and re-read with OCR
  while the RAW layer is preserved (`pages.rawText`) for transparency. The
  count is announced ("N page(s) had an unreadable text layer…").
- **Raw vs reading text are stored separately.** `pages.text` is the reading
  text (paragraph-joined); `pages.rawText` keeps the line-faithful layer.
- **Two synchronized viewing modes.** *Reading view* (structured text with
  heading styles, configurable font family/size/line spacing, active sentence
  highlighted WITHOUT weight changes or layout shift) and *Original view*
  (the faithfully rendered page with zoom — pinch/buttons/Ctrl+wheel — and a
  translucent highlight over the reading region whenever line coordinates
  exist). Accessible switch in the reader toolbar on both platforms.
- **Reprocess Document.** Any document can be re-extracted in place with the
  current engine: the original file, document id, reading history and
  completed flag are preserved, and bookmarks are RELOCATED by their anchor
  sentence text (bookmarks now store `anchorText`). Downgrades (moved to the
  page start only) are reported, never silent.
- Tables are read row-major with cell boundaries preserved (cells never join
  into "KofiMensah"); multi-column pages are read column-by-column without
  interleaving; dates, names, identifiers, amounts, section references and
  citations survive exactly. Nothing is invented or "corrected".

## §2 Android text-to-speech failure (highest priority)

The reported symptom — highlighting moves but no speech — is addressed with
a full hardening pass, since several independent defects produce it:

- **Manifest TTS service declaration** (`<queries><intent
  android.intent.action.TTS_SERVICE/>`): without it, Android 11+ package
  visibility hides every installed engine and `TextToSpeech` cannot bind.
  This was missing and is mandatory.
- **Wait-for-init:** reading cannot start while the engine is initializing;
  the UI reports "speech engine is starting" instead of pretending.
- **Language/voice-data verification:** `setLanguage` results are checked
  (locale → en → en-US fallbacks); when no voice data is installed, reading
  is blocked with actionable guidance plus an **Install voice data** button
  (engine install intent). Missing data no longer produces per-utterance
  instant "completions" that silently advance highlighting.
- **`speak()` return values are checked.** A refused utterance never enters
  the playing state.
- **No false playing state, no advancement on failure:** the reader only
  shows *playing* for engine-accepted utterances; failures stop AT the failed
  sentence and the position is kept.
- **Stale-callback safety:** utterance ids carry a generation counter that is
  bumped on stop/skip/reinit, so late callbacks from cancelled playback can
  never move the position.
- **Audio focus + routing:** speech plays as media/speech content
  (`USAGE_MEDIA` + `CONTENT_TYPE_SPEECH`), audio focus is requested on
  playback and abandoned on pause/stop/focus-loss (a call stops reading
  cleanly and announces it).
- **Muted-volume detection:** a muted media stream refuses to start reading
  with an explicit "press volume up" message instead of silently reading.
- **Test Voice control in Settings** with a diagnostics panel: engine name
  and count, language + data status, selected voice and offline capability,
  media volume. The selected voice is preserved across sentences (no resets).
- Status announcements go to the accessibility live region when TalkBack is
  running and through Tobi's own TTS otherwise — no duplicated speech.

**Honest scope:** no Android hardware exists in the build environment, so
audible playback on-device is NOT claimed. The exact manual procedure is in
`docs/ACCESSIBILITY-TESTING-REPORT.md` §1B; the Settings Test Voice +
diagnostics make it a two-minute check on the pilot device.

## §3 Synchronized highlighting and auto-scrolling

- Sentence-level scrolling (not paragraph-level): the Android reader measures
  each sentence's y-offset inside its paragraph and scrolls the list so the
  spoken sentence stays at a stable viewport anchor; long paragraphs and page
  boundaries are handled. Windows scrolls the document with an animated
  offset computed from the sentence run's position.
- Smooth automatic movement; **no keyboard or screen-reader focus stealing**
  (no `BringIntoView`, no `requestFocus` during scrolling).
- **Follow Reading** toggle (on by default) + **Return to current reading
  position** action on both platforms.
- **Windows highlight restoration fixed:** the previous highlighted sentence
  now restores BOTH its background AND its original font weight — 0.1.1
  cleared the background but left sentences bold. The active sentence is
  highlighted with background only, never weight.

## §4 UI/UX redesign

One design system across both apps: premium light/dark palettes, a dedicated
**high-contrast accessibility mode** (black/white/yellow, also auto-activated
with the system high-contrast setting on Windows), consistent buttons and
cards, visible keyboard focus indicators everywhere, large-text-safe layouts.

- **Windows:** sidebar navigation shell, continue-reading + action cards and
  recent documents on Home, card-based Settings, restyled Help, a compact
  reader toolbar with the view-mode switch, secondary actions (export/share/
  reprocess) grouped in an accessible More menu, and a dedicated playback
  bar (transport, position, speed, Follow Reading).
- **Android:** Material 3 refinements — greeting header, Continue reading
  card, action cards and recents on Home; badge + status chips on documents;
  grouped Settings with Test Voice; redesigned reader with mode switch in the
  top bar; camera capture buttons now read **"Take photo"** and **"Read
  pages"** with separate extended accessibility descriptions, uniform
  dimensions, and automatic stacking at large accessibility font scales.
- First-run **onboarding** on both platforms.

## §5 My Documents — search, filtering and history

- Search matches titles, ORIGINAL FILE NAMES and the **full text of every
  page** (FTS4 index on Android; FTS5 on Windows when the bundled SQLite
  provides it, with a documented LIKE fallback).
- Filters: document type; reading status (unread / in progress / completed);
  bookmarked only; import-date, last-opened-date and **actual reading-date**
  ranges. Sort by title, newest, oldest, recently read. Clear Filters,
  result counts, accessible empty and loading states.
- **Reading history data model:** one `reading_events` row per day a
  document is read — a document is discoverable from EVERY historical
  reading date, not just the latest opening.
- Indexed queries, 300 ms debounced search, virtualized lists. **Verified
  with 10,000 synthetic document records** (50,000 pages, 56 MB): all
  queries 0.1–24 ms p95 (see `docs/TEST-RESULTS.md` §9 and `tests/perf`).

## §6 Additional reliability corrections found in the sweep

- **Windows `LoadDocument` crash (latent, never released):** the 0.1.1 code
  read a column index that was never in the SELECT — every Windows document
  open would have thrown. Fixed with an explicit column list.
- Image imports now **preserve the original files** (`original-N`) alongside
  the processed pages, so image documents can be reprocessed too.
- Deletion clears reading events and FTS rows; the FTS index is rebuilt for
  reprocessed documents; reprocess cleans stale page images.
- Reader view headings use semantic heading roles (TalkBack heading
  navigation, UIA heading levels on Windows).
- §1-§3 of the first TA-001A round remain covered by their regression tests.

## Schema

Additive migration v3 on both platforms (existing data preserved and FTS
back-filled — verified in `tests/perf` Part 1): `pages.rawText`,
`documents.originalFileName`, `documents.completed`, `bookmarks.anchorText`,
`reading_events`, `pages_fts`.

## Honest gaps

Real-device OCR, audible Android playback, TalkBack/NVDA/JAWS passes and
install-over-0.1.0 upgrades have NOT been performed in the build environment
(no Android device, no Windows host). Every such acceptance item ships with
an exact manual procedure in the accessibility report, and nothing is claimed
as passed that was not run. WPF/Compose screenshots likewise require real
runners; the redesigned UI is shipped in code and the manual procedure
documents how to capture the required screenshots for the pilot review.
