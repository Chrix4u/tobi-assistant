# Platform expansion — macOS / iOS (TA-012) architecture note

Status: **architecture only. No macOS or iOS code exists in this repository.**
This note records how the current design carries over so the decision to start
is an engineering plan, not a rewrite.

## What is already portable

| Layer | Windows | Android | macOS / iOS path |
| --- | --- | --- | --- |
| Core decisions (layout engine, OCR merge, screen-reader core, Braille, voice intents, format extraction) | C# `core/dotnet` | Kotlin twins (`domain/`) | The Kotlin twins compile on iOS/macOS through Kotlin Multiplatform (K/N) without Android dependencies — they use only `kotlin.stdlib`, `org.json` (replaceable) and `java.util.zip` (replaceable with `platform.Foundation`/`zlib`). Alternatively the C# core runs unchanged under .NET on macOS / .NET MAUI on iOS. |
| Speech synthesis | `System.Speech` | `android.speech.tts` | `AVSpeechSynthesizer` (both) — offline voices per language; `IScreenSpeech`/the speaker contract is already an interface |
| Screen reader | UI Automation adapter | `AccessibilityService` adapter | macOS: the `AXUIElement` accessibility API through an app that is trusted in Privacy → Accessibility; iOS: no third-party screen-reader API exists — an app can only make its **own** UI accessible (UIAccessibility) and use `UIAccessibilitySpeechAssistant`-style speech. A TalkBack/Narrator-equivalent Tobi Screen on iOS is **not possible** for third parties; only the in-app reader can be self-voicing. |
| Braille | built-in translator, simulated display | built-in translator | Same core; Braille display hardware on macOS/iOS goes through the OS Braille display support — no custom HID driver should be written |
| Voice commands | `SpeechRecognitionEngine` | `SpeechRecognizer` | `SFSpeechRecognizer` with `requiresOnDeviceRecognition = true`; the shared `TobiVoiceEngine` decides everything after the transcript |
| Documents | PdfPig, Docnet, Tesseract | pdfbox-android, ML Kit | PDFKit (native, both) for text; Vision framework OCR (`VNRecognizeTextRequest`) on-device — no Tesseract needed |
| Storage | SQLite + FTS5 | Room + FTS5 | SQLite + FTS5 through GRDB or the same raw schema (`core/contracts`) |

## Hard constraints to honour from day one

- Keep essential accessibility **offline**; Apple's on-device speech and OCR
  make that straightforward, but network permission must still be absent unless
  an optional AI feature is enabled.
- macOS accessibility access requires the user to grant it in System Settings;
  the app must never try to bypass that prompt (same rule as UIAccess on Windows).
- Signing: an Apple Developer certificate and notarisation are required to ship
  outside the App Store; keep signing credentials outside the repository exactly
  like the Android keystore.
- Privacy manifests (iOS 17+/macOS 14+) must declare microphone (voice
  commands) and camera (magnifier, OCR) usage with user-facing strings.

## Suggested order

1. macOS reader app (SwiftUI) using the C# core via a small .NET CLI service or
   the Kotlin core via K/N — reader, TTS, formats import.
2. macOS Tobi Screen via the AX API behind the existing `AccessibilityNode`
   contract (the adapter maps `AXUIElement` exactly as the Windows adapter maps
   UIA).
3. iOS reader app (self-voicing; no system-wide screen reader possible).
