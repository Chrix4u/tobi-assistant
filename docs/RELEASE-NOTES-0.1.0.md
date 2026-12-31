# Tobi Assistant 0.1.0 release notes — pilot TA-001

**Date:** 31 December 2026 · **Tag:** v0.1.0 · **Commit:** see SHA256SUMS.txt

Tobi Assistant is an AI-era accessibility companion for blind and
low-vision professionals. This pilot delivers the complete offline document
reading workflow on Android and Windows for the initial pilot user — a
visually impaired lawyer in Ghana.

## Highlights

- **Scan and Read (Android):** photograph one or more pages; spoken
  confirmation for every capture; offline recognition on the phone.
- **Open Document:** import images and PDFs (native text PDFs are read
  directly; scanned pages are recognized automatically).
- **Read aloud:** play, pause, resume, stop; 0.5×–3× speed; sentence,
  paragraph and page navigation with live highlight.
- **Search & bookmarks:** jump to any match; bookmarks and reading position
  persist across restarts.
- **Accessible exports:** plain text and searchable PDF (original page image
  plus invisible selectable text); share from the app.
- **Privacy:** the Android app has no internet permission at all; Windows
  makes zero network calls. Delete anything — or everything — permanently
  from Settings.
- **Accessibility first:** TalkBack-optimized Android UI; UI Automation,
  keyboard mnemonics and live-region status on Windows; large type, dark and
  light themes, spoken progress and errors everywhere.

## Artifacts

| Artifact | Purpose |
| --- | --- |
| `Tobi-Assistant-0.1.0.apk` | Android 7.0+ sideload install (signed) |
| `Tobi-Assistant-0.1.0-Portable-win-x64.zip` | Windows 10/11 x64, no-install, self-contained |
| `Tobi-Assistant-0.1.0-Setup.exe` | Windows installer (built by CI / Inno Setup on Windows) |
| `tobi-assistant-source-0.1.0.zip` | Complete source of this release |
| `SHA256SUMS.txt` | SHA-256 checksums for every artifact |

## Requirements

- Android: 7.0+ (2016), camera optional (file import works without it).
- Windows: 10/11 x64; no runtime installation needed (self-contained build);
  at least one system voice for speech.

## Known limitations

See `docs/KNOWN-LIMITATIONS.md` — most importantly: AI modules (Tobi AI,
Vision, Voice, Screen) are intentionally not included in this pilot; manual
TalkBack/NVDA device testing is still outstanding and is the acceptance gate
before wider release.

## Verification

`docs/TEST-RESULTS.md` records the automated test runs behind this release,
and `docs/ACCESSIBILITY-TESTING-REPORT.md` details the accessibility audit
and remaining device-test requirements.
