# Automated test results — Tobi Assistant 0.1.1 (TA-001A)

All commands below were executed in the release build environment on
1 January 2027 (2-core Linux sandbox, Debian 13, 8 GB RAM). Nothing here is
simulated; outputs are quoted from the actual runs. The TA-001A review
required regression tests for every corrected defect — they are marked **[P2-17]**.

## 1. .NET Core unit tests — 44/44 PASSED

Command:

```
dotnet test core/dotnet/TobiAssistant.Core.Tests/TobiAssistant.Core.Tests.csproj -c Release
```

Result (SDK 8.0.428):

```
Passed!  - Failed: 0, Passed: 44, Skipped: 0, Total: 44, Duration: 932 ms
```

| Area | Tests | Verify |
| --- | --- | --- |
| Segmentation (existing) | 7 | paragraphs, de-hyphenation, legal citations `v.` / `s. 5 (1)`, sentence index |
| Search (existing) | 2 | case-insensitive, page/paragraph/sentence location |
| PDF round-trip (existing, updated) | 4 | text pages, overflow pages, extraction pipeline |
| **[P2-17]** Unicode preservation | 6 inline + 1 | Ɛ/Ɔ/ɛ/ɔ, GH¢, “curly quotes”, naïve café survive export → re-extract; WinAnsi transliteration gone |
| **[P2-17]** Long words hard-broken, zero loss | 1 | a 300-char word round-trips with all 300 characters counted in the extracted output |
| **[P2-17]** Invisible OCR lines never truncated | 1 | a 300-char line at a narrow position round-trips with all 300 characters |
| **[P2-17]** Landscape image pages | 1 | A4 page, image embedded, all words inside the media box (P0-3 crop defect) |
| **[P2-17]** Failed/empty pages preserved | 1 | an empty page still emits a page (P0-5 numbering) |
| **[P2-17]** Unrepresentable characters counted, not silent | 1 | emoji → counted in `UnrepresentableCharacters`, rest of text intact |
| TrueType parser | 3 | cmap/hmtx/head parsing; Ghanaian glyph coverage; missing glyph reported |
| **[P2-17]** Mixed-content classification | 6 | native/hybrid/scanned/empty; logo-vs-content-image; confidence validity |
| **[P2-17]** Native/OCR merge without duplicates | 4 | image text appended once; punctuation/case variants detected as duplicates |
| **[P2-17]** Orientation policy | 3 | retry threshold; best-pass selection; tie-breaking |
| **[P2-17]** Page-fit geometry | 5 | portrait/landscape centered; extreme aspect ratios inside the page; font-size fitting |

## 2. Android JVM unit tests — 28/28 PASSED

Toolchain: Gradle wrapper 8.9 · AGP 8.5.2 · Kotlin 2.0.20 · Temurin JDK 17 ·
Android SDK platform 34. Command (same invocation CI uses):

```
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

Result — HTML report counters (failed/ignored/total): `['28', '0', '0']`,
i.e. **28 passed, 0 failed, 0 ignored** (10 segmentation + 4 search +
**[P2-17]** 6 classification/merger + **[P2-17]** 4 page-fit math +
**[P2-17]** 3 orientation + 1 low-confidence policy). The Kotlin policy
twins run the same cases as the .NET suite, keeping both platforms'
behaviour identical.

## 3. Android lint — PASSED, 0 errors (P2-15)

`lintRelease` runs with `abortOnError = true` and the accessibility checks
(ContentDescription, ClickableViewAccessibility, LabelFor) **fatal**:

- 0 errors, 0 fatal findings. (The first run caught 2 errors — both
  `AppLinkUrlError` false positives on the Open-With VIEW filters — fixed
  with a documented `tools:ignore` since Tobi opens `content://` files, not
  http app links.)
- Remaining warnings are cosmetic/third-party (unused resources, newer
  dependency versions available, icon shape suggestions, a TrustAll
  warning inside bundled ML Kit/Play-Services bytecode) and do not gate
  the build; the full report ships in the workflow artifact
  `android-test-and-lint-reports`.

## 4. Android release build — PASSED, verified (P2-19/P2-20)

```
BUILD SUCCESSFUL in 17m 13s
```

`aapt dump badging` of the shipped APK:

```
package: name='com.lightworldtech.tobiassistant' versionCode='2' versionName='0.1.1'
uses-permission: name='android.permission.CAMERA'        <- the only permission
```

Stable identifier + versionCode 2 → **updates installed 0.1.0 in place**.
`apksigner verify`:

```
Signer #1 certificate DN: CN=Tobi Assistant, OU=Mobile,
  O=Lightworld Technologies Limited, L=Accra, C=GH
Signer #1 certificate SHA-256 digest:
  d829c84923f885a92edd05f5885a5797f9a0f34e701630888d4c30c7e734bac4
```

Same official key as 0.1.0. APK size 57,194,998 bytes.

## 5. Windows build — PASSED, 0 warnings

Cross-compiled from Linux (`EnableWindowsTargeting`), self-contained
publish includes the bundled Unicode font and Tesseract model:

```
dotnet build  apps/windows/src/TobiAssistant/TobiAssistant.csproj -c Release -r win-x64
Build succeeded. 0 Warning(s). 0 Error(s).
```

Portable package: `Tobi-Assistant-0.1.1-Portable-win-x64.zip`
(DejaVuSans.ttf + tessdata/eng verified inside the archive).

## 6. Dependency vulnerability scanning — PASSED (P2-16)

- NuGet: `dotnet list package --vulnerable --include-transitive` → no
  vulnerable packages in either project (the CI job now FAILS the build on
  any finding, by exit code and report text).
- Android: `scripts/audit_android_deps.py` resolved the full
  releaseRuntimeClasspath tree and checked every coordinate against the
  GitHub Advisory Database — no matched advisories. (Maven-ecosystem
  advisory coverage is thinner than npm/pip; Dependabot alerting remains
  the second net and the limitation is documented.)

## 7. Fixture regeneration — PASSED

```
python3 -I scripts/make_test_images.py
dotnet run --project tests/fixtures/pdf-fixture-gen -- tests/fixtures
native_text.pdf: 2 pages, valid PDF
multipage_scanned.pdf: 3 pages, valid PDF
mixed.pdf: 3 pages, valid PDF
large_text.pdf: 100 pages, valid PDF
```

Fixtures are rebuilt with the Unicode-font builder; ground truth for the
pending on-device acceptance run is `tests/fixtures/GROUND-TRUTH.md`.

## 8. Could NOT be performed in this environment (unchanged disclosure)

1. TalkBack / NVDA / JAWS manual passes — no device, no Windows host.
2. On-device OCR execution (ML Kit needs Android; Tesseract natives are
   Windows-only) — **no real-device OCR or screen-reader test is claimed
   anywhere in this release**.
3. Braille display output verification.
4. Reading an Android-produced exported PDF on a device (the .NET twin of
   the export writer is fully round-trip tested with PdfPig; the Android
   path uses PDFBox's subsetter against API signatures verified from the
   shipped AAR).
