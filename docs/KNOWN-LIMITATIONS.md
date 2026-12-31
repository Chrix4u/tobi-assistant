# Known limitations — Tobi Assistant 0.1.0 (TA-001 pilot)

Everything below is a conscious pilot-scoped decision. Per the master
directive, features that are not implemented are documented here — the app
contains **no stub buttons** for anything on this list.

## Not yet implemented (roadmap: docs/ROADMAP.md)

1. **Tobi AI, Tobi Vision, Tobi Study, Tobi Voice, Tobi Legal (AI parts),
   Tobi Screen** — no AI, image-description, voice-command or
   screen-reading features exist in 0.1.0. The AI provider contract is
   specified (`core/contracts` §8) but unimplemented.
2. **Camera capture on Windows** — Windows 0.1.0 imports files only
   (camera scanning is Android-only this release).
3. **Batch conversion** (directive §3, Converter) — one document at a time.
4. **Braille display testing** — not performed; Compose/WPF expose standard
   text semantics that braille drivers consume, but this is unverified.
5. **Automatic skew/rotation correction** — EXIF orientation is respected and
   ML Kit handles moderate tilt; strongly skewed pages may recognize poorly.
   The Android pilot does not rotate images algorithmically when recognition
   fails (documented candidate for TA-002).

## Platform behaviour differences

6. **Pause** — Windows pauses mid-sentence (native engine feature); Android
   stops and re-speaks the current sentence on resume (no reliable
   cross-engine pause API in Android TTS).
7. **Searchable-PDF export of native-text PDFs** reflows text (font and
   layout are not preserved); page-per-page mapping applies to scanned
   pages only. The original file is of course untouched.
8. **Windows dark theme** applies to the app's own chrome; when Windows High
   Contrast is active, system colours take precedence.

## Recognition limits

9. OCR accuracy depends on the input: clean print ≈ excellent; blurred,
   low-contrast or handwritten content degrades. Uncertain lines can carry
   low confidence and the app flags low-confidence pages internally; it never
   invents text, but it cannot always tell the user *which* words were
   uncertain in this release (full confidence surfacing is TA-002).
10. **English-only** in this pilot (ML Kit Latin; Tesseract `eng` fast model
    bundled). Other languages ship after legal-user validation.
11. Curly quotes and special letters (Ɛ, Ɔ) are transliterated in PDF exports
    so the text layer renders in every reader; stored text keeps the
    originals.

## Testing gaps (also see ACCESSIBILITY-TESTING-REPORT.md)

12. TalkBack and Windows screen-reader **manual device testing** has not yet
    been performed — the pilot needs one pass with a blind tester before
    general release.
13. ML Kit / Tesseract recognition was **not executed** in the build
    environment (no Android device; Tesseract natives are Windows-only).
    Fixture images were generated from known ground-truth text and the
    fixtures' validity was verified structurally; on-device recognition
    testing is the first item of the acceptance checklist.
14. Encrypted/password-protected PDFs are reported as corrupt rather than
    prompting for a password (TA-002).

## Scale limits (safety valves, not hard failures)

15. Images are processed at up to 2400 px on the long side; PDF render scale
    is capped at 3×. These bounds keep memory flat on low-end phones.
16. Search caps displayed results at 200/50 hits (Android/Windows) — the cap
    exists to keep the list navigable with a screen reader.
