# Tobi Assistant — Architecture (v0.1.0, TA-001)

## 1. Goals and constraints

| Requirement | Architectural consequence |
| --- | --- |
| Blind and low-vision users complete the whole reading workflow unaided | Every screen is built accessibility-first: semantics, focus order, ≥48–64dp targets, spoken status, keyboard parity |
| Confidential documents (lawyers, clinicians) | **Offline-first**: OCR/reading/search/export never touch the network. Android declares no `INTERNET` permission. Windows makes zero network calls |
| Two platforms now, more later (macOS, iOS, web, braille) | Platform apps are thin shells over versioned contracts in `core/contracts`; all shared logic is duplicated behind identical rules with mirrored unit tests, not shared code, so any future platform can implement the same contracts |
| AI must never be a hard dependency | AI is a *pending* contract (`IAiProvider`); the pilot has zero AI-coupled code paths |
| Upgrades must not strand users | Stable identifiers: `com.lightworldtech.tobiassistant` (Android), stable MSI `UpgradeCode`/Inno `AppId` (Windows); schema-versioned local database |

## 2. System overview

```
                     ┌──────────────────────────────────────────┐
                     │  Platform shell (UI + accessibility)     │
                     │  Android: Compose single-activity        │
                     │  Windows:  WPF shell + views             │
                     └───────────────┬──────────────────────────┘
                                     │ uses
                     ┌───────────────▼──────────────────────────┐
                     │  Application services                    │
                     │  Import pipeline · Reader/TTS · Library  │
                     │  Export · Settings · Announcements        │
                     └───────────────┬──────────────────────────┘
              implements              │             implements
     ┌────────────────────────────────┴────────────────────────────┐
     │                 core/contracts (v1)                         │
     │  IOcrEngine · IDocumentParser · IPdfRenderer               │
     │  ITextToSpeechEngine · ITextSegmenter · IDocumentExporter  │
     │  ILibraryRepository          (+ pending: IAiProvider,      │
     │                               ISpeechRecognizer,           │
     │                               IAccessibilityBridge)        │
     └─────────────────────────────────────────────────────────────┘
          │ Android implementations            │ Windows implementations
          │ ML Kit OCR                         │ Tesseract 5 (+ bundled eng)
          │ PDFBox port + PdfRenderer          │ PdfPig + Docnet (PDFium)
          │ Android TTS                        │ System.Speech voices
          │ Room/SQLite                        │ Microsoft.Data.Sqlite
          │ PDFBox (searchable PDF out)        │ SearchablePdfBuilder (in-house, no dep)
```

## 3. The import pipeline (identical behaviour on both platforms)

```
images/camera captures ──► decode (EXIF-oriented, ≤2400px) ──► contrast enhance
                                                                    │
PDF ──► native text extraction ──┬─ enough text ──► paragraphs ────┤──► page stored
                                └─ scanned ──► render ──► OCR ─────┘      (text + image + OCR line boxes)
```

- **Decision rule:** an extracted page with < ~30 characters of native text is
  treated as scanned and OCR'd.
- **OCR line boxes** (text + pixel rectangles) are stored per page as JSON.
  They drive the invisible text layer of the searchable-PDF export.
- **Contrast enhancement:** grayscale 1st/99th-percentile stretch, applied
  only when the histogram shows poor range (faint photocopies, dim photos).
- **Failure isolation:** corrupt/empty files, damaged PDFs and unreadable
  pages produce spoken user-facing errors; one bad page never aborts a whole
  import (the page is stored empty and flagged).

## 4. The reader model

- `TobiDocument → pages → paragraphs → sentences` with a stable global
  sentence index (`SentenceRef{page, paragraph, sentence, global}`).
- The TTS engine speaks **one sentence per utterance**, keyed by global index.
  On completion the reader advances, which keeps the spoken sentence and the
  highlighted sentence in lock-step and makes position persistence trivial.
- Navigation operates on the same index: sentence/paragraph/page steps are
  index computations, so search hits and bookmarks jump with one call.
- Pause/resume: Windows uses the engine's native pause; Android re-speaks
  from the current sentence (Android TTS has no reliable cross-engine pause).
- Reading position is persisted continuously (Room / SQLite) and restored on
  document open, across app restarts.

## 5. Accessible export

- **Plain text**: UTF-8, `Page N` headers.
- **Searchable PDF**: scanned pages keep the original page image with an
  invisible (`3 Tr`) text layer positioned from the stored OCR line boxes —
  the export looks like the original but is fully selectable, searchable and
  screen-reader-readable. Native-text pages are reflowed into visible text
  pages (overflow continues onto extra pages rather than losing content).
  The .NET writer is a from-scratch, dependency-free PDF generator
  (`core/dotnet/SearchablePdfBuilder.cs`) whose round-trip is unit-tested by
  re-opening its output with PdfPig; Android uses the PDFBox port.
- Originals are never modified; exports always go to user-chosen locations
  (SAF on Android, SaveFileDialog on Windows).

## 6. Accessibility architecture

| Layer | Android | Windows |
| --- | --- | --- |
| Semantics | Compose `semantics {}` names/descriptions on every control; live-region status | `AutomationProperties.Name/HelpText/LiveSetting` on every control |
| Focus | Natural top-to-bottom traversal, focus moved into each view | Tab order preserved, focus into each view, Alt mnemonics (`_Read aloud`) |
| Announcements | `announceForAccessibility` + optional app-TTS status speech | UIA live region + optional app-TTS status speech |
| Type scale | User font-scale slider re-derives the whole typography | 18–22pt base styles + user font-scale slider |
| Contrast | Material 3 light/dark palettes, ≥4.5:1 body text | Light/dark palettes; Windows High Contrast passes through to system colors |
| Input | 56–76dp touch targets; keyboard/switch access | Full keyboard operation; Space/Enter on buttons; Ctrl+F for search |

## 7. Data and privacy model

- Storage: Android `filesDir/documents/<id>/` + Room; Windows
  `%AppData%\LightworldTech\TobiAssistant\documents\<id>\` + SQLite. Same
  schema on both (see `core/contracts` §7).
- Deletion is cascade + filesystem removal; "Delete all data" wipes both.
- Settings are local-only (SharedPreferences / JSON file).
- No analytics, no crash-reporting SDK, no accounts. Documents are untrusted
  data; nothing within them is ever executed.

## 8. What is intentionally absent (see KNOWN-LIMITATIONS.md)

All Tobi AI, Tobi Vision, Tobi Voice, Tobi Screen, Tobi Legal (AI parts),
Tobi Study and camera capture on Windows are **not** in the pilot; no stub
buttons exist for them. They activate through the pending contracts listed in
`core/contracts/README.md` without breaking v1 behaviour.
