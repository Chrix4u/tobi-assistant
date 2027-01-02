# Dependency and licence inventory — Tobi Assistant 0.1.1

Generated 31 December 2026 from the build files used for this release.

## Android app (apps/android)

| Dependency | Version | Licence | Role |
| --- | --- | --- | --- |
| org.jetbrains.kotlin / plugin.compose | 2.0.20 | Apache-2.0 | Language + Compose compiler |
| com.android.application (AGP) | 8.5.2 | Android SDK Terms | Build tooling |
| androidx.compose BOM | 2024.09.03 | Apache-2.0 | UI framework |
| androidx.compose.material3 | (BOM) | Apache-2.0 | Accessible components |
| androidx.activity:activity-compose | 1.9.2 | Apache-2.0 | Activity + result APIs |
| androidx.lifecycle (runtime/viewmodel/compose) | 2.8.6 | Apache-2.0 | ViewModels, state flow collection |
| androidx.core:core-ktx | 1.13.1 | Apache-2.0 | Core utilities |
| com.google.mlkit:text-recognition | 16.0.1 | Google ML Kit Terms (on-device, offline) | Bundled Latin OCR model |
| com.tom_roush:pdfbox-android | 1.8.10.3 | Apache-2.0 | PDF text extraction + searchable-PDF writing |
| org.bouncycastle (bcprov/bcpkix/bcutil-jdk15to18, transitive via pdfbox-android) | 1.87 (constrained; pdfbox pins 1.68) | MIT (Bouncy Castle licence) | PDF-encryption handling inside pdfbox; constrained to the patched release because 1.68 has published critical advisories |
| androidx.room (runtime/ktx/compiler) | 2.6.1 | Apache-2.0 | Local database |
| androidx.camera (core/camera2/lifecycle/view) | 1.3.4 | Apache-2.0 | Scan and Read capture |
| androidx.exifinterface | 1.3.7 | Apache-2.0 | Photo orientation |
| kotlinx-coroutines (incl. -play-services) | 1.8.1 | Apache-2.0 | Async; ML Kit Task bridging |
| JUnit | 4.13.2 | EPL-1.0 | Unit tests |

Notes: no ads/telemetry/network libraries of any kind. The APK requests **no
internet permission**. ML Kit's bundled recognizer runs entirely on-device.

## Windows app (apps/windows/src/TobiAssistant)

| Dependency | Version | Licence | Role |
| --- | --- | --- | --- |
| .NET 8 (LTS) runtime + WPF | 8.0 | MIT | Framework (self-contained bundle) |
| Tesseract | 5.2.0 | Apache-2.0 | OCR engine wrapper |
| — tessdata eng fast model | 2023 build | Apache-2.0 | Offline English OCR model (bundled in repo) |
| Docnet.Core | 2.6.0 | MIT | PDFium wrapper: PDF page rendering |
| Microsoft.Data.Sqlite | 8.0.34 | Apache-2.0 | Local database |
| System.Speech | 8.0.0 | MIT | Windows TTS voices |
| System.Drawing.Common | 8.0.34 | MIT | Bitmap pipeline |
| UglyToad.PdfPig (id: `PdfPig`) | 0.1.16 | Apache-2.0 | Native PDF text extraction + export round-trip tests |

## Core library (core/dotnet/TobiAssistant.Core)

| Dependency | Version | Licence | Role |
| --- | --- | --- | --- |
| PdfPig | 0.1.16 | Apache-2.0 | PDF text extraction + test verification |

The searchable-PDF *writer* is developed in-house
(`SearchablePdfBuilder.cs` + `TrueTypeFont.cs`, no third-party PDF writer).

## Bundled font (both platforms)

| Component | Licence | Role |
| --- | --- | --- |
| DejaVu Sans (`core/fonts/DejaVuSans.ttf`, 760 KB) | Bitstream Vera licence — free redistribution with the notice; licence text shipped as `DejaVu-LICENSE.txt` | Embedded Unicode font for searchable-PDF export (Ɛ, Ɔ, ¢, typographic quotes) |

## Test/dev tooling

| Tool | Licence |
| --- | --- |
| xunit / xunit.runner.visualstudio 2.9.x / 2.8.2 | Apache-2.0 / MIT |
| Microsoft.NET.Test.Sdk 17.11.1 | MIT |
| Gradle 8.9 (wrapper) | Apache-2.0 |
| Inno Setup 6 (CI) | Inno Setup Licence (free use) |
| WiX (optional MSI definition) | MS-PL |

## Optional native component (not bundled)

| Component | Licence | Status |
| --- | --- | --- |
| liblouis (Braille translator, loaded at run time by `core/dotnet/.../LiblouisTranslator.cs`) | LGPL-2.1-or-later | **Not distributed with Tobi.** The owner may place a liblouis build and its tables in the app's `liblouis` folder; doing so requires shipping liblouis's licence text and source offer. See `docs/BRAILLE-EVALUATION.md`. |

The Braille dot-pattern tables compiled into the core (`BrailleTables.cs` /
`BrailleTables.kt`) contain only the numeric dot assignments of the Unified
English Braille standard and the North American Braille Computer Code; they
were extracted by `tools/gen-braille-tables.py` from the liblouis reference
tables and contain no table text.

## Distribution notes

- The Windows build is **self-contained**: .NET 8 runtime files (MIT) are
  redistributed inside the app folder as permitted by the licence.
- The Android APK embeds ML Kit native libraries and the bundled Latin OCR
  model under the ML Kit terms of service (on-device use, no network).
- All notice files ship in the application package; third-party licences are
  reproduced here and in `LICENSE`.
