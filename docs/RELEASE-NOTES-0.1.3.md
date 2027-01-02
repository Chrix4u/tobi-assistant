# Tobi Assistant 0.1.3 release notes — TA-001B pilot-defect correction round

**Date:** 2 January 2027 · **Tag:** v0.1.3 · **Status: TEST CANDIDATE**
**(pre-release)** — the manual device acceptance gate (P0-06) has NOT been
passed; see "Test-candidate status" below.

Implements the TA-001B directive after the owner's v0.1.2 pilot testing:
document reconstruction accuracy, Android document loading (the hybrid
reader defect), Android speech reliability, male/female voice selection,
and the Windows toolbar overflow. Signing key, application id and database
schema (v3) are unchanged — v0.1.3 **updates installed 0.1.0/0.1.1/0.1.2 in
place** with all documents, bookmarks, reading history and settings intact
(Android `versionCode` 4).

## P0-01 — Document reconstruction engine (C# core + Kotlin twin)

- **Numbered clauses are now recognized BEFORE paragraph grouping.** In
  0.1.2, classification happened after grouping, so clauses merged into the
  preceding paragraph whenever spacing/indent signals were absent. The new
  marker grammar recognizes: multi-digit clauses ("10.", "12."), bracketed
  numbering ("1)"), multi-level numbering ("2.1", "1.2.3"), nested legal
  numbering ("12(a)", "5(1)(ii)"), alphabetic clauses ("a.", "bb."), Roman
  numerals ("i.", "iv.", "iii.", "xiv." — validated subtractive grammar),
  and parenthesized labels ("(a)", "(12)", "(iii)").
- **Citation guard:** wrapped citations at line starts ("…under section /
  5(1) of the Act…", "12.5 per cent…") and citation abbreviations ("s.",
  "no.") are NOT clauses; a marker only starts a new clause after a line
  that plausibly ends one (sentence/clause end, heading, party row, or
  another clause — so a wrapped clause followed by the next number still
  splits).
- **Hanging indentation:** continuation lines inside a numbered clause stay
  inside their clause. 0.1.2's indent rule split every continuation of a
  hanging-indent clause into a new paragraph.
- **Centered headings and document titles** form their own blocks (tight
  spacing merges consecutive centered lines; a vertical break separates
  "BETWEEN" from the court header). **Party identification rows**
  ("KOFI MENSAH … PLAINTIFF", "PLAINTIFF: Kofi Mensah", 20 role words) are
  always their own blocks, never merged into body text.
- **Geometry first:** grouping decisions now come from marker text, X
  alignment, centering and font size; the vertical-gap rule is the LAST
  signal. Short all-caps lines classify as headings ("AFFIDAVIT OF …").
- **Conservative hyphenation:** a line ending "-" now joins WITHOUT adding
  or removing any character — the hyphen is always preserved exactly as the
  document shows it ("GH-SC" rejoins with no injected space; "claims -"
  with a spaced dash joins with a space). 0.1.2 silently rewrote
  "inter-\npretation" → "interpretation" and injected spaces into split
  identifiers; both are gone. No paraphrasing or correction of legal text.
- Regression: the new synthetic court fixture (`tests/fixtures/legal_court.pdf`,
  owner-screenshot structure, fictional parties) reconstructs with every
  clause separate and all names, dates, amounts exact — asserted by
  automated tests on both platforms.

## P0-03 — Android document import (the hybrid reader defect)

**Root cause fixed:** on mixed-content pages the importer stored the MERGED
native+OCR text in `pages.text` but encoded the NATIVE-ONLY layout into the
layout JSON — and the reader prefers layout blocks, so text recognized from
embedded images was stored but INVISIBLE in Reading view.

- Hybrid pages now encode a COMBINED layout: native lines/blocks PLUS the
  image-only OCR lines (with boxes, scaled to PDF points) and paragraph
  blocks grouped from them. All recognized content is represented, with no
  duplication (box-aware duplicate filtering) — on both platforms.
- **Originals are copied BEFORE processing** (not after success), so a
  mid-import failure can never leave a readable document whose original is
  missing; a failed copy fails the import with a clear storage message.
- **Cooperative cancellation:** a Cancel button appears while an import is
  running; the import stops at the next page boundary, the partial document
  is removed, and the user hears "Import canceled. Nothing was saved."
- Import progress, accessible error messages and retry are unchanged
  (working); page rendering stays bounded (≤2400 px long side, bitmaps
  recycled per page) so large files cannot exhaust memory; reprocess keeps
  bookmarks (relocated by anchor) and reading history.

## P0-04 — Android speech reliability

Built on the 0.1.2 hardening, this round closes the remaining silent
failure modes:

- **Timeout watchdog:** an utterance the engine ACCEPTED but never started
  (or never finished) is declared failed after an adaptive deadline and the
  reader stops AT that sentence — the "highlight moves but nothing speaks"
  engine death can no longer freeze a false playing state.
- **Long sentences are chunked** to the engine's real input limit
  (`TextToSpeech.getMaxSpeechInputLength()`); the sentence counts as
  completed only when its LAST chunk finished; chunk boundaries prefer
  spaces and clause punctuation, and no text is altered.
- **`setVoice()` results are checked** — a refused voice selection is
  visible in diagnostics instead of pretending the voice is active.
- **Error codes mapped:** Android TTS error codes (synthesis failure,
  network-required, network timeout, invalid request, output failure,
  service failure, not-installed-yet) and `onStop` interruptions produce
  readable reasons; none of them ever advance the position.
- **Audio focus:** LOSS_TRANSIENT pauses and **auto-resumes on focus gain**;
  CAN_DUCK keeps speaking under notifications; permanent LOSS stops. The
  position is always kept.
- **Explicit playback phases:** idle / queued (engine accepted) / speaking
  (engine confirmed audio) / paused / completed / failed — the UI and
  screen-reader announcements reflect the real state.
- **Diagnostics panel** now shows the active audio route (speaker / wired /
  Bluetooth), audio-focus state, the last engine error, selected voice
  gender and voice-apply failures.
- **Offline speech fallback:** evaluated per the directive — see
  `docs/SPEECH-FALLBACK-EVALUATION.md`. Bundling an engine (GPLv3 eSpeak /
  60–120 MB-per-voice Piper) is deferred with licensing/performance
  reasoning and a TA-002 acceptance gate; the shipped fallback is the
  hardened system-engine layer with install/repair flows. Document text is
  never transmitted to any external service (offline-only voices enforced).

## P0-05 — Male and female voices

- **Windows:** System.Speech reports VERIFIED gender metadata
  (`VoiceInfo.Gender`) for every installed voice. New preference group in
  Settings: **System default / Male / Female** with honest availability
  counts ("N male, N female voices installed…"), resolved through
  `SelectVoiceByHints` — never simulated with pitch. Voice preview, speed
  and pitch are unchanged; the preference persists.
- **Android:** gender is taken ONLY from engine-reported metadata
  (`Voice.features` gender tokens, or voice names that literally contain
  male/female). The Settings preference chips show **System default /
  Male / Female**; unavailable preferences are disabled with an accessible
  "not available on this device" state and an honest explanation when the
  engine reports no gendered voices. No identifier guessing, no pitch
  tricks. Resolution prefers offline voices of the requested gender.

## P1-01 — Windows toolbar overflow

- The toolbar was re-docked: Back (left) → Search + More (right) → the
  **Reading/Original view switch (right, always visible)** → title LAST as
  the fill element, so long document titles truncate with an ellipsis and
  can never push controls off screen (the owner's screenshot defect).
- The title's tooltip and accessible name always carry the FULL title.
- Secondary actions (add bookmark, bookmark list, reprocess, export text,
  export searchable PDF, share) moved into the accessible More menu.
- Android portrait/landscape, playback-bar accessibility, auto-scroll
  without focus stealing, themes and large-font behaviour are unchanged
  (regression-covered).

## P0-02 — Original preservation (unchanged guarantees, verified)

Three representations per document: the untouched original file
(`original.pdf` / `original-N`) — now copied before processing —; the
structured reading document (layout blocks with reading order); and speech
segments linked to page + coordinates (sentence index → layout lines →
Original-view highlight rectangles). **Original view now renders the
untouched original image for image/camera documents too** (0.1.2 rendered
the contrast-enhanced copy); PDFs render `original.pdf` as before. Page
position and highlighting stay synchronized across the two views.

## Schema and compatibility

No schema change (v3 stands); migration tests re-run. Android versionCode 4
/ versionName 0.1.3; Windows installer keeps its AppId/UpgradeCode.

## Test-candidate status (honest gates)

This release is published as a **pre-release test candidate**. Automated
coverage (see `docs/TEST-RESULTS.md`): 106/106 .NET unit tests, Android JVM
tests incl. the new engine/chunker/hybrid suites, Android lint with fatal
accessibility checks, Windows build 0 warnings, migration + 10,000-record
performance harness, security audit. **NOT performed in the build
environment** (no Android device, no Windows host): audible male/female
playback, real-device OCR acceptance over the fixtures, TalkBack/NVDA/JAWS
passes, install-over-0.1.2 upgrade, offline (airplane-mode) reading,
screenshots. Each has an exact manual procedure in
`docs/ACCESSIBILITY-TESTING-REPORT.md` §TA-001B; none is claimed as passed.
