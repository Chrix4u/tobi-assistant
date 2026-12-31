# core/contracts — Versioned interface contracts (v1)

These are the stable seams of Tobi Assistant. Every platform implements the
same behaviour behind the same contract, so modules (and AI providers) can be
swapped without touching the apps. **Anything in a v1 contract must keep its
name, meaning and failure semantics until a v2 is published.**

## 1. IOcrEngine — offline OCR (v1)

| Aspect | Contract |
| --- | --- |
| Operation | `recognize(bitmap/page) → { lines: [{ text, box, confidence? }], blocks, width, height, lowConfidence }` |
| Placement | On-device only; no network calls. |
| Fidelity | Recognized text must never be invented or "corrected" silently; uncertainty surfaces via confidence and is dropped below threshold. |
| Android | `domain/OcrEngine.kt` + `ocr/MlKitOcrEngine.kt` (ML Kit, bundled Latin model). |
| Windows | `Services/TesseractOcrEngine.cs` (Tesseract 5 + bundled `eng` fast model). |

## 2. IDocumentParser — PDF text extraction (v1)

| Aspect | Contract |
| --- | --- |
| Operation | `extractPageText(pdf, pageIndex) → text with paragraph breaks` |
| Rule | Text-based pages return their embedded text; scanned pages (< ~30 extractable characters) are routed to IOcrEngine through IPdfRenderer. |
| Android | `data/repository/DocumentRepository.kt` (PDFBox port) + `android.graphics.pdf.PdfRenderer`. |
| Windows | `core/dotnet/PdfPigTextExtractor.cs` (PdfPig) + `Services/DocnetPdfRenderer.cs` (PDFium). |

## 3. IPdfRenderer — page-to-image rendering (v1)

`renderPage(pdf, pageIndex, maxSide) → bitmap`. Used to OCR scanned pages and
to re-render originals for export. Android: `PdfRenderer`; Windows: Docnet.

## 4. ITextToSpeechEngine — speech output (v1)

| Aspect | Contract |
| --- | --- |
| Operation | `speakSentence(index, text)`, `stop()`, pause/resume (native where available), live rate/pitch/voice changes. |
| Sequencing | One sentence per utterance, keyed by global sentence index; the engine reports completion so the reader can sync highlighting. |
| Announcements | Status messages are announced via the accessibility layer; app-voice announcements only when the user enables them (they must never clobber active reading). |
| Android | `speech/TobiSpeaker.kt` (system TTS; pause = stop-and-remember). |
| Windows | `Services/SpeakerService.cs` (System.Speech; true pause/resume). |

## 5. ISentenceIndex / ITextSegmenter — reading model (v1)

Paragraphs split on blank lines (hard wraps joined, hyphens de-hyphenated);
sentences split on `. ! ?` with a legal-abbreviation guard (`v.`, `s. 5 (1)`,
`No.`, `Mr.` …). Identical rules in Kotlin (`domain/TextSegmenter.kt`) and C#
(`core/dotnet/TextSegmenter.cs`), covered by mirrored unit tests.

## 6. IDocumentExporter — accessible export (v1)

| Aspect | Contract |
| --- | --- |
| Plain text | UTF-8, `Page N` headers, one block per page. |
| Searchable PDF | Scanned pages: original image + invisible (Tr 3) text layer positioned on OCR line boxes. Native-text pages: reflowed text pages. Originals are never modified. |
| Verification | Every implementation must round-trip: export → re-open → the text extracts. (Unit-tested on .NET with PdfPig; on-device for Android.) |
| Android | `data/repository/ExportService.kt` (PDFBox port). |
| Windows | `core/dotnet/SearchablePdfBuilder.cs` (no third-party PDF writer). |

## 7. ILibraryRepository — local persistence (v1)

Tables: `documents(id, title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition)`,
`pages(id, documentId, pageIndex, text, imagePath?, imageWidth, imageHeight, layoutJson?, fromOcr)`,
`bookmarks(id, documentId, pageIndex, paragraphIndex, sentenceIndex, globalSentenceIndex, label, createdMs)`.
Identical schema on Android (Room) and Windows (SQLite) so a future sync tool
can merge both. Deletion is cascade and permanent (privacy directive §7).

## 8. Pending contracts (reserved names, not implemented in v0.1.0)

- **IAiProvider** — interchangeable cloud/local AI models for Tobi AI, Tobi
  Vision, Tobi Study, Tobi Legal. Credentials live in user-controlled storage,
  never in the app. No provider coupling.
- **ISpeechRecognizer** — Tobi Voice (spoken commands, dictation).
- **IAccessibilityBridge** — Tobi Screen (UI Automation on Windows,
  AccessibilityService on Android), always opt-in and OS-authorized.

See `docs/ROADMAP.md` for the release plan that activates these.
