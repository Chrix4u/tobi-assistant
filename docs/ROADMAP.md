# Implementation roadmap

> **Note (2 January 2027):** the active plan is the TA-MASTER-003 directive,
> whose milestone numbers differ from the original TA-001…TA-006 scheme below
> (TA-002 = Windows screen reader, TA-003 = Android AccessibilityService,
> TA-004 = Braille, …). The live status of every module is
> [`docs/CAPABILITY-MATRIX.md`](CAPABILITY-MATRIX.md); the sections below are
> kept as the original feature plan.

## TA-001 — Pilot (v0.1.0, delivered 31 December 2026) ✅

Accessible home · image import · Android camera capture · multipage PDF import
· offline OCR (ML Kit / Tesseract) · native PDF text extraction · TTS with
play/pause/resume/stop · sentence/paragraph/page navigation · reading speed ·
document search · bookmarks · reading-position persistence · text export ·
searchable-PDF export (image + invisible text layer) · sharing · light/dark
themes · accessible settings · spoken progress and errors · automated unit
tests · CI with releases and dependency scanning.

**Post-pilot hardening (immediate next):** TalkBack + NVDA/JAWS manual test
passes, on-device OCR acceptance run over `tests/fixtures`, rotate/borrow the
production keystore decision, Play Store listing preparation (optional).

## TA-002 — Reading quality (v0.2.x)

- OCR confidence surfacing (flag uncertain words for the user, never invent).
- Automatic skew/rotation correction; retry recognition at alternate
  orientations when the first pass is empty.
- Password-protected PDF import (explicit password prompt).
- Batch conversion and folder watch (Converter).
- Word-level navigation and spelling mode in the reader.
- Braille display validation.
- Additional OCR languages (starting with French).

## TA-003 — Tobi Legal (v0.3.x)

- Legal navigators: jump between numbered clauses, sections, schedules.
- Parties / dates / case-reference extraction with page references.
- Legal terminology explainer (offline glossary first, then AI).
- Document comparison (diff two versions, spoken summary of changes).

## TA-004 — Tobi AI (v0.4.x, behind `IAiProvider`)

- Interchangeable AI provider settings (cloud keys stored locally, never in
  the shipped app; optional fully-local models).
- "Talk to Tobi": question answering over imported documents with page
  references; source text always quoted verbatim, AI answers clearly marked.
- Summarize and explain complex documents.
- Translation for supported languages.

## TA-005 — Tobi Vision & Tobi Study (v0.5.x)

- Photo and screenshot description; charts/diagrams explanation; colour and
  object identification; uncertainty communicated explicitly.
- Study mode: revision questions from academic materials, textbook
  navigation.

## TA-006 — Tobi Voice & Tobi Screen (v0.6.x+)

- Spoken commands, dictation, voice-driven search and reading control.
- Screen-content recognition and description; coexistence with TalkBack,
  NVDA, JAWS, Narrator; strictly opt-in, OS-authorized accessibility APIs
  only; explicit confirmation for all consequential actions.

## Platform expansion (parallel track)

macOS → iOS/iPadOS → accessible web, each implementing the same
`core/contracts` seams; braille hardware validation on every platform.
