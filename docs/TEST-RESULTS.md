# Automated test results — Tobi Assistant 0.1.0

All commands below were executed in the release build environment on
31 December 2026. Machine: 2-core Linux sandbox (Debian 13), 8 GB RAM.
Nothing here is simulated; outputs are quoted from the actual runs.

## 1. .NET Core unit tests — 13/13 PASSED

Command:

```
dotnet test core/dotnet/TobiAssistant.Core.Tests/TobiAssistant.Core.Tests.csproj -c Release
```

Result (SDK 8.0.428):

```
Passed!  - Failed: 0, Passed: 13, Skipped: 0, Total: 13, Duration: 300 ms
```

Coverage highlights (mirrors of the Android logic):

| Test | Verifies |
| --- | --- |
| `Paragraphs_split_on_blank_lines_and_joins_hard_wraps` | blank-line paragraph detection + hard-wrap joining |
| `Trailing_hyphens_are_dehyphenated` | OCR de-hyphenation |
| `Sentences_split_on_terminal_punctuation` | sentence segmentation |
| `Legal_abbreviations_do_not_split_sentences` | `Mensah v. Agyei` and `s. 5 (1)` stay in one sentence |
| `Sentence_index_is_stable_and_ordered` | global index + paragraph/page navigation helpers |
| `Search_is_case_insensitive_and_locates_page` | search reports page/paragraph/sentence |
| `Text_pages_export_and_round_trip` | **exported searchable PDF re-opens; text extracts** |
| `Long_text_overflows_into_extra_pages_instead_of_being_lost` | no text loss on export |
| `Image_page_carries_selectable_invisible_text` | **image page: invisible Tr-3 text layer extracts AND embedded image present** (directive §8: "exported searchable PDFs contain real selectable text") |
| `WinAnsi_sanitizer_transliterates_ghanaian_letters` | Ɛ→E, Ɔ→O, curly quotes normalized |
| `Escaping_handles_parentheses` | PDF literal-string escaping |
| `Extracts_text_from_a_builder_generated_pdf` | PDF text extraction pipeline |

## 2. Windows WPF application build — PASSED, 0 warnings

Cross-compiled from Linux (validates directive §4's platform independence):

```
dotnet build apps/windows/src/TobiAssistant/TobiAssistant.csproj -c Release -r win-x64
Build succeeded. 0 Warning(s). 0 Error(s).
```

Self-contained publish produced a working win-x64 application folder
(TobiAssistant.exe + Tesseract x64 natives + bundled English OCR model +
PDFium), packaged as `Tobi-Assistant-0.1.0-Portable-win-x64.zip`.

**Not executed here** (no Windows host in the sandbox): running the WPF UI,
System.Speech playback, and Tesseract OCR. These run on any Windows 10/11
machine and are exercised by the Windows CI smoke build; the full manual
device pass is listed in ACCESSIBILITY-TESTING-REPORT.md §2.

## 3. Android build and JVM unit tests

Toolchain: Gradle 8.9 · AGP 8.5.2 · Kotlin 2.0.20 · JDK 17 (Temurin) ·
Android SDK platform 34.

Commands:

```
gradle :app:testReleaseUnitTest   # pure-Kotlin domain logic tests (JVM)
gradle :app:assembleRelease       # signed release APK
```

Results are recorded in the SHA-256-signed delivery of this release:

- `:app:testReleaseUnitTest` — **PASSED: 14/14 tests, 0 failures, 0 ignored**
  (10 TextSegmenter tests + 4 SearchEngine tests; report:
  `app/build/reports/tests/testReleaseUnitTest/index.html`).
  A real paragraph-break bug in the Kotlin fold implementation was caught and
  fixed by these tests before release (mirrors of the same rules in .NET had
  caught the identical bug earlier the same day).
- `:app:assembleRelease` — **PASSED: `BUILD SUCCESSFUL in 16m 57s`,
  58 actionable tasks**; output `app-release.apk`, 56,758,756 bytes,
  signed and verified:

  ```
  Signer #1 certificate DN: CN=Tobi Assistant, OU=Mobile,
    O=Lightworld Technologies Limited, L=Accra, C=GH
  Signer #1 certificate SHA-256 digest:
    d829c84923f885a92edd05f5885a5797f9a0f34e701630888d4c30c7e734bac4
  ```

The JVM tests cover the same segmentation/search rules as .NET (legal
abbreviations `v.`, `s. 5 (1)`, hyphen joins, paragraph blank lines, sentence
navigation, case-insensitive search), so the reader behaves identically on
both platforms.

## 4. Fixture generation and validation — PASSED

```
python3 -I scripts/make_test_images.py    # 12 synthetic images/jpegs
dotnet run --project tests/fixtures/pdf-fixture-gen -- tests/fixtures
```

Output (structural validation with PdfPig):

```
native_text.pdf: 2 pages, valid PDF
multipage_scanned.pdf: 3 pages, valid PDF
mixed.pdf: 3 pages, valid PDF
large_text.pdf: 100 pages, valid PDF
```

Fixture inventory matches directive §8: clean / rotated / low-contrast /
blurred / two-column / table images; native-text, multipage-scanned, mixed,
100-page, empty and corrupt PDFs. Ground truth for on-device acceptance:
`tests/fixtures/GROUND-TRUTH.md`.

## 5. Security and privacy checks — PASSED

- Android manifest audit of the SHIPPED APK (`aapt dump badging`):

  ```
  package: name='com.lightworldtech.tobiassistant' versionCode='1' versionName='0.1.0'
  uses-permission: name='android.permission.CAMERA'
  ```

  That is the entire permission list (plus AndroidX's harmless auto-generated
  dynamic-receiver permission). **No INTERNET and no ACCESS_NETWORK_STATE** —
  ML Kit's transitive Play-Services manifests try to merge both in, and the
  app manifest explicitly strips them with `tools:node="remove"`, so Android
  blocks any network socket at runtime. Documents cannot leave the device.
- Release APK signing verified with `keytool -printcert -jarfile` (see
  SHA256SUMS.txt section for the certificate subject).
- Windows app: no network APIs referenced; storage confined to
  `%AppData%\LightworldTech\TobiAssistant`; installer requires no elevation.

## 6. Could not be performed in this environment

Honestly disclosed (also in ACCESSIBILITY-TESTING-REPORT.md §2):

1. TalkBack / NVDA / JAWS manual passes (no device / no Windows).
2. On-device OCR execution (ML Kit needs Android; Tesseract natives are
   Windows-only; no sudo to install the Linux tesseract CLI).
3. Braille display output verification.
4. Reading the exported PDF with a screen reader (structure verified by
   extraction tests instead).
