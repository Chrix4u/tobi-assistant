# Tobi Assistant

**Your Intelligent Accessibility Companion**
Lightworld Technologies Limited · Latest published **v0.3.0 pre-release test candidate** (physical acceptance pending)

Tobi Assistant enables blind and visually impaired people — lawyers, students,
healthcare professionals and everyone else — to read printed and digital
documents independently:

- **Scan and Read** — photograph a document with the phone camera and listen to it; sideways photos are auto-retried at other orientations.
- **Open Document** — import images (JPEG/PNG/WEBP) and PDFs, including scanned PDFs. On Android, also **Share** from WhatsApp, Gmail or any file manager, and **Open With** for PDFs.
- **Offline OCR** — ML Kit on Android, Tesseract on Windows. Nothing is uploaded: the Android app has **no internet permission at all**.
- **Read aloud** — play/pause/resume/stop, speed and pitch control, sentence/paragraph/page navigation with the spoken sentence highlighted. Speech errors stop at the failed sentence and are announced — never skipped.
- **Mixed-content PDFs** — native text preserved verbatim; embedded image text recognized and merged without duplicates; unreadable, empty and low-confidence pages are announced, never skipped silently.
- **Search & bookmarks** — find any word, jump to results, bookmark your place; reading position survives restarts.
- **Accessible exports** — plain text and **searchable PDF** (page image plus an invisible, selectable OCR text layer). Unicode (Ɛ, Ɔ, ¢) is preserved; no characters are ever truncated.
- **Accessible by design** — TalkBack on Android, Narrator/NVDA/JAWS on Windows, keyboard navigation, large type, dark and light themes, spoken progress and errors, in-app Help, offline-only voice enforcement.

## Repository layout

```
apps/android            Kotlin + Jetpack Compose app (ML Kit, PDFBox port, CameraX, Room)
apps/windows            C# / .NET 8 WPF app (Tesseract, PdfPig, Docnet, System.Speech)
core/contracts          Versioned interface contracts shared across platforms
core/dotnet             Platform-neutral C# core (document model, segmenter, search, PDF writer)
docs                    Architecture, build, user guide, QA and security documentation
tests/fixtures          Synthetic QA documents (images, PDFs) + generator tools
scripts                 Build helper scripts (icons, fixtures)
.github/workflows       Android and Windows CI, releases, dependency scanning
```

## Building

- Android: see [docs/BUILD-INSTRUCTIONS.md](docs/BUILD-INSTRUCTIONS.md) — APK in one Gradle command.
- Windows: one `dotnet publish` (works on Windows; also cross-buildable from Linux thanks to `EnableWindowsTargeting`), installer via Inno Setup (CI does this automatically).

## Documentation

| Document | Purpose |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, data flow, contracts, privacy model |
| [docs/BUILD-INSTRUCTIONS.md](docs/BUILD-INSTRUCTIONS.md) | Build, test, sign and package on both platforms |
| [docs/USER-GUIDE.md](docs/USER-GUIDE.md) | Installation and everyday use with a screen reader |
| [docs/ACCESSIBILITY-TESTING-REPORT.md](docs/ACCESSIBILITY-TESTING-REPORT.md) | What was tested and what still needs device testing |
| [docs/TEST-RESULTS.md](docs/TEST-RESULTS.md) | Automated test evidence from the release build |
| [docs/RELEASE-NOTES-0.1.1.md](docs/RELEASE-NOTES-0.1.1.md) | Changes in the TA-001A correction release |
| [docs/RELEASE-NOTES-0.1.2.md](docs/RELEASE-NOTES-0.1.2.md) | Second correction round: extraction rewrite, speech fixes, UI redesign, search & history |
| [docs/KNOWN-LIMITATIONS.md](docs/KNOWN-LIMITATIONS.md) | Honest list of what the pilot does not do |
| [docs/DEPENDENCIES-LICENSES.md](docs/DEPENDENCIES-LICENSES.md) | Full dependency and licence inventory |
| [docs/ROADMAP.md](docs/ROADMAP.md) | TA-002 and beyond |

## Privacy

Tobi Assistant is **offline-first**: OCR, text extraction, reading, search and
exports all run on the device. No account, no analytics, no document-content
telemetry. Users can permanently delete any document — or everything — from
Settings.

© 2026 Lightworld Technologies Limited. All rights reserved.
