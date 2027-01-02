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
PDF ──► TextLayoutEngine (0.1.2) ─┬─ reliable + text-only ──► blocks ──┤──► page stored
                                   ├─ unreliable layer ──► render + OCR ──┤     (text = reading text,
                                   ├─ hybrid (image) ──► merge, no dupes ─┤      rawText = raw layer,
                                   └─ scanned/empty ──► render + OCR ────┘      layoutJson = v2 lines/blocks)
                                └─ scanned ──► render ──► OCR ─────┘      (text + image + OCR line boxes)
```

- **Classification (TA-001A P0-1):** each page is classified from its
  native-text length AND whether it embeds a content image (>=150px on a
  side or >=40k px area — logos/bullets don't count). The 0.1.0 single
  30-character threshold is gone. Native text is kept verbatim; mixed
  (hybrid) pages additionally gain unique embedded-image text via
  normalized containment dedupe; blank pages are stored empty instead of
  being OCR'd into garbage.
- **Orientation retry (P1-13):** when an image's first OCR pass recognizes
  fewer than 40 characters, the importer retries at 90/180/270 degrees and
  keeps the pass with the most text.
- **OCR line boxes + confidences** (text, pixel rectangles, confidence) are
  stored per page as JSON. Boxes drive the invisible text layer of the
  searchable-PDF export; confidences flag low-confidence pages (schema v2)
  which the reader announces (P0-6).
- **Contrast enhancement:** grayscale 1st/99th-percentile stretch, applied
  only when the histogram shows poor range (faint photocopies, dim photos).
- **Failure isolation (P0-5):** corrupt/empty files and password-protected
  PDFs produce explicit spoken errors (P1-12); unreadable pages are STORED
  (page numbering preserved) and counted, and the import summary announces
  how many pages were unreadable, empty, low-confidence or contained image
  text. Nothing is skipped silently.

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
- **Searchable PDF**: every exported page is A4 with the page image fitted
  and CENTERED (never cropped — the 0.1.0 landscape-cropping defect is
  fixed, P0-3). Scanned pages keep the original image with an invisible
  (`3 Tr`) text layer positioned from the stored OCR line boxes;
  native-text pages are reflowed. **No characters are ever truncated
  (P0-2):** over-long invisible lines shrink toward 4pt and then stack on
  segments below; over-long words hard-break across lines. **Unicode is
  preserved (P0-4):** both platforms embed DejaVu Sans (Bitstream Vera
  licence) as an Identity-H CID font; the .NET writer builds the
  CIDFontType2 dictionary, per-glyph widths and a ToUnicode CMap from
  scratch (`core/dotnet/TrueTypeFont.cs` + `SearchablePdfBuilder.cs`),
  while Android uses PDFBox's subsetter. Characters without glyphs are
  transcribed and REPORTED, never silent. The .NET writer's round-trip is
  unit-tested by re-opening its output with PdfPig.
- Originals are never modified; exports always go to user-chosen locations
  (SAF on Android, SaveFileDialog on Windows), and the per-document export
  cache is removed when the document is deleted (P1-11).

## 6. Accessibility architecture

| Layer | Android | Windows |
| --- | --- | --- |
| Semantics | Compose `semantics {}` names/descriptions on every control; live-region status | `AutomationProperties.Name/HelpText/LiveSetting` on every control |
| Focus | Natural top-to-bottom traversal, focus moved into each view | Tab order preserved, focus into each view, Alt mnemonics (`_Read aloud`) |
| Announcements | `announceForAccessibility` + optional app-TTS status speech | UIA live region + optional app-TTS status speech |
| Type scale | User font-scale slider re-derives the whole typography | 18–22pt base styles + user font-scale slider |
| Contrast | Material 3 light/dark palettes, ≥4.5:1 body text | Light/dark palettes; Windows High Contrast passes through to system colors |
| Input | 56–76dp touch targets; keyboard/switch access | Full keyboard operation; Space/Enter on buttons; Ctrl+F for search |

## 6A. Tobi Screen — the screen-reader layer (TA-002 / TA-003)

Tobi Screen reads the operating system's accessibility tree, not Tobi's own
UI. It follows the directive's replaceable-interface rule:

```
core/dotnet/TobiAssistant.Core/Screen/        (Kotlin twin: domain/screen/)
  ScreenReaderModels    AccessibilityNode, roles, Verbosity, PunctuationMode,
                        EchoMode, SpeechPriority, Announcement, IScreenSpeech
  ScreenReaderFormatter what to say for a focused control / caret / selection;
                        password values are never read; punctuation shaping
  SpeechScheduler       which announcement speaks when: Critical > Focus >
                        Normal > Low, equal priorities queue, Low is dropped
                        while busy, 3rd repeat within a window is dropped
  VirtualNavigator      collect / next / previous over headings, links, form
                        controls; element lists; continuous reading

apps/windows/…/Services/Screen/TobiScreenService.cs     UIA adapter
apps/android/…/screen/TobiAccessibilityService.kt       AccessibilityService adapter
```

The adapters are deliberately thin: they map platform nodes onto
`AccessibilityNode`, forward events, and deliver speech through
`IScreenSpeech`. All policy lives in the tested core so both platforms behave
identically. Speech synthesis is `SpeakerService` (Windows) / `TobiSpeaker`
(Android) behind the same `IScreenSpeech` shape.

Privacy invariants (tested): password fields are identified by the platform's
own flag and their text is never fetched; keyboard echo is per-event and
discarded (no buffer history, no persistence); no screen capture anywhere;
Windows runs only after explicit consent, Android is enabled only through
system accessibility settings and never requests key-event filtering.

See `docs/SCREEN-READER-EVALUATION.md` for the UI Automation / UIAccess /
Authenticode evaluation and `docs/CAPABILITY-MATRIX.md` for status.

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
