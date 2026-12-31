# Tobi Assistant 0.1.1 release notes — TA-001A correction release

**Date:** 1 January 2027 · **Tag:** v0.1.1
**Supersedes:** v0.1.0 (TA-001 pilot)

This release implements every mandatory correction from the independent
architectural review (TA-001A). The application identifier, schema and
signing key are unchanged from 0.1.0, so 0.1.1 **updates installed versions
in place** (Android `versionCode` 2; Windows installer AppId/UpgradeCode
unchanged; local database migrates v1 → v2 preserving documents, bookmarks
and reading positions).

## P0 — Document accuracy

- **Mixed-content PDF detection (P0-1):** the simplistic 30-character
  threshold is replaced by per-page classification. Native text is preserved
  verbatim; pages that ALSO embed content images (charts, photos, stamps)
  are rendered and OCR'd, and the image text is merged in without
  duplicates (normalized containment matching). Blank pages are no longer
  OCR'd into garbage.
- **Zero truncation (P0-2):** searchable-PDF export no longer discards
  characters to fit widths. Over-long invisible lines shrink to 4pt and then
  stack on segments below; over-long words in reflowed text hard-break
  across lines. Verified by regression tests that count every character in
  the round-tripped output. Characters the font cannot represent are
  transcribed and reported — never silent.
- **Page geometry fixed (P0-3):** every exported page is A4 with the image
  fitted and centered; the 0.1.0 defect that cropped landscape pages is
  fixed and covered by tests.
- **Unicode preserved (P0-4):** exports embed DejaVu Sans as an Identity-H
  CID font with a generated ToUnicode CMap. Ɛ, Ɔ, ¢, typographic quotes and
  accented letters survive the round trip (test-verified on .NET with
  PdfPig; Android uses PDFBox's subsetter).
- **Page numbering and failure reporting (P0-5):** every page is stored
  even when rendering or recognition fails; imports announce how many pages
  were unreadable, empty, low-confidence, or contained image text.
- **Low-confidence surfacing (P0-6):** per-line recognition confidence is
  captured (Tesseract 0–100 normalized; ML Kit where reported), persisted
  per page (schema v2) and announced by the reader when the user reaches
  the page.
- **Speech errors (P0-7):** Android TTS failures stop playback at the failed
  sentence with a clear announcement — never counted as completed.

## P1 — Accessibility and privacy

- **Share / Open With (P1-8):** Android now receives shared images and PDFs
  from WhatsApp, Gmail and file managers (SEND, SEND_MULTIPLE, VIEW), with
  spoken progress and automatic opening in the reader.
- **Offline voices enforced (P1-9):** private-document mode refuses
  network-dependent TTS voices by default, substitutes an offline voice
  with an announcement, and explains clearly when no offline voice exists.
  (Windows voices are local by design.)
- **LocalAppData migration (P1-10):** Windows storage moved from roaming to
  local AppData; the first 0.1.1 run migrates existing data and announces
  the outcome. Nothing is lost.
- **Deletion reporting (P1-11):** deleting a document (or everything) also
  removes its cached exports; any files that fail to delete are announced.
- **Password-protected PDFs (P1-12):** explicit, accessible error on both
  platforms instead of "corrupt file".
- **Orientation handling (P1-13):** near-empty OCR results trigger a
  90/180/270 retry that keeps the best pass; Windows applies EXIF
  orientation to photos.
- **In-app Help (P1-14):** a full Help and Quick Start screen on both
  platforms, written for screen-reader reading order.

## P2 — Build and release quality

- **Lint + accessibility checks in CI (P2-15):** `lintRelease` runs in the
  Android workflow with accessibility issues fatal.
- **Enforced vulnerability scanning (P2-16):** the NuGet scan now FAILS the
  build on findings; a new Android job checks every resolved dependency
  against the GitHub Advisory Database (with the coverage caveat documented).
  The enforcement proved itself immediately: the first run **failed the build**
  on Bouncy Castle 1.68 (pinned transitively by pdfbox-android — 2 critical,
  2 high, 7 medium advisories, including GHSA-9pwp-9qqc-pr26 and
  GHSA-574f-3g2m-x479). The release forces the same Bouncy Castle artifacts
  up to the patched **1.87** release; compatibility with pdfbox-android was
  verified statically and the audit now passes (see
  `docs/TEST-RESULTS.md` §6).
- **Regression tests (P2-17):** 44 .NET Core tests (was 13) + 28 Android JVM
  tests (was 14) covering every corrected defect: long lines, long words,
  landscape images, mixed content, Unicode round trips, failed pages,
  orientation policy, page-fit geometry, deletion reporting.
- **Version-derived artifacts (P2-18):** CI and the installer derive names
  and versions from the project files — nothing is hard-coded.
- **Stable identity (P2-19):** unchanged application ID and official signing
  key; in-place upgrades work.
- **Checksums (P2-20):** SHA-256 for every release artifact in
  `SHA256SUMS*.txt`.

## Verification and honest gaps

All test evidence is in `docs/TEST-RESULTS.md`. Real-device OCR and
screen-reader (TalkBack/NVDA/JAWS) testing have still not been performed —
see `docs/ACCESSIBILITY-TESTING-REPORT.md` §2. Nothing in this release
claims otherwise.
