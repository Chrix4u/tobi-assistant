# Automated test results — Tobi Assistant 0.1.2 (TA-001A second round)

All commands below were executed in the release build environment on
2 January 2027 (2-core Linux sandbox, Debian 13, 8 GB RAM; .NET SDK
8.0.428, Temurin JDK 17, Gradle 8.9, AGP 8.5.2, Android SDK platform 34).
Nothing here is simulated; outputs are quoted from the actual runs. Where a
number is still pending because the run had not finished when this document
was drafted, the delivery report states it — test results are never invented.

## 1. .NET Core unit tests — 68/68 PASSED

Command:

```
dotnet test core/dotnet/TobiAssistant.Core.Tests/TobiAssistant.Core.Tests.csproj -c Release
```

Result (SDK 8.0.428):

```
Passed!  - Failed: 0, Passed: 68, Skipped: 0, Total: 68, Duration: 985 ms
```

New in 0.1.2 (all marked **[§1]**):

| Area | Tests | Verify |
| --- | --- | --- |
| Layout engine — pure | 9 | adaptive word-gap threshold (bimodal vs uniform), explicit whitespace, tight kerning not split, baseline clustering, de-hyphenation join + hyphen-before-uppercase kept |
| Layout engine — fixtures | 7 | multi-column page read column-by-column (no interleaving); table rows row-major with "Kofi Mensah"/"GH¢1,250.00"/"12 March 2024" intact and un-joined; slide heading detected + order kept + page number excluded; legal references exact ("s. 5 (1)", "Mensah v. Boakye [2024] GHSC 12, 34", "GH¢2,500.00", "(a)" items, "12.5 per cent"); broken-text-layer fixture flagged; raw vs reading text separation; native-text fixture round-trip |
| Text-layer reliability | 9 | FFFD, private-use soup, cid: markers, controls, space starvation, symbol soup; normal text and short strings pass; unreliable layers route to `PageKind.UnreliableText` |
| 0.1.1 regression suite | 43 | segmentation, search, searchable-PDF round trips incl. Unicode (Kofi Ɛdu Boakye Ɔwusu, GH¢), no-truncation, landscape fit, ImportPolicy/NativeOcrMerger/OrientationPolicy twins |

## 2. Android JVM unit tests — 48/48 PASSED

Command (same invocation CI uses):

```
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

Result — HTML report counters (failed/ignored/total): `['0', '0', '48']`, i.e.
**48 passed, 0 failed**. The suite adds 20 Kotlin-twin tests for the new
engine (`TextLayoutEngineTest` — multi-column ordering, table rows, heading
detection, list items including the parenthesized "(a)" legal form, page
numbers, de-hyphenation; `TextLayerReliabilityTest` — every detector signal
plus the OCR routing decision; `BookmarkRelocatorTest` — exact anchor
relocation, page fallback, empty index) to the 28 existing tests.

## 3. Android lint — PASSED, 0 errors (accessibility checks fatal, §4)

`lintRelease` runs with `abortOnError = true` and ContentDescription /
ClickableViewAccessibility / LabelFor fatal. **0 errors, 0 accessibility
findings.** Remaining warnings are cosmetic/third-party: UnusedResources (28),
newer-Gradle-dependency suggestions (14), PluralsCandidate (11),
AutoboxingStateCreation (5), icon shape/duplicates (10), one TrustAll inside
bundled ML Kit bytecode (1). The full report ships in the workflow artifact.

## 4. Schema migration + 10,000-record performance — ALL CHECKS PASSED (§5)

```
dotnet run --project tests/perf -c Release
```

Part 1 — v2 → v3 migration (real SQLite, both platforms' SQL): documents,
pages, text, bookmarks and reading positions survive; rawText/
originalFileName/completed/anchorText columns added correctly; reading-date
filtering and FTS work on the migrated database — **12/12 checks passed**.

Part 2 — 10,000 documents × 5 pages (50,000 pages, 56 MB database), 10
iterations each, p95 (this exact SQL runs on Android and Windows):

| Query | avg | p95 | results |
| --- | --- | --- | --- |
| List all (recently read) | 0.1 ms | 0.5 ms | 10,000 |
| Title search 'Kofi' | 0.7 ms | 1.0 ms | 770 |
| **Full-text search 'affidavit' (FTS5)** | **21.3 ms** | **23.6 ms** | 10,000 |
| Filter: pdf | 0.6 ms | 0.7 ms | 6,666 |
| Filter: unread | 0.6 ms | 1.1 ms | 2,000 |
| Filter: in progress | 1.1 ms | 4.8 ms | 8,000 |
| Filter: completed | 0.5 ms | 0.7 ms | 1,000 |
| Filter: bookmarked | 1.1 ms | 1.3 ms | 1,429 |
| Filter: read in date range | 1.6 ms | 1.7 ms | 29 |

**Every query < 24 ms p95** — far inside the 500 ms CI assertion. FTS5 is
available in the bundled Microsoft.Data.Sqlite (verified); on builds without
it the LIKE fallback is used and documented. The same harness runs in the
Windows CI workflow.

## 5. Windows build — PASSED, 0 warnings

```
dotnet build apps/windows/src/TobiAssistant/TobiAssistant.csproj -c Release -r win-x64
Build succeeded. 0 Warning(s). 0 Error(s).
```

## 6. Regression fixtures — regenerated and versioned

`tests/fixtures` now includes, in addition to the 0.1.1 set:
`multicolumn.pdf`, `table.pdf`, `slides.pdf`, `legal.pdf`,
`broken_layer.pdf` (deliberately corrupted ToUnicode → private-use garbage).
Ground truth for on-device runs: `tests/fixtures/GROUND-TRUTH.md`.

## 7. Android release build — PASSED, verified

```
BUILD SUCCESSFUL in 17m 44s
```

`aapt dump badging` of the shipped APK:

```
package: name='com.lightworldtech.tobiassistant' versionCode='3' versionName='0.1.2'
uses-permission: name='android.permission.CAMERA'   <- the only runtime permission
```

(also `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, a signature-scoped permission
AGP auto-generates; it grants nothing to other apps. No INTERNET permission —
verified.) `apksigner verify`:

```
Signer #1 certificate SHA-256 digest:
  d829c84923f885a92edd05f5885a5797f9a0f34e701630888d4c30c7e734bac4
```

Same official key as 0.1.0/0.1.1 → in-place update. APK size 58,543,407 bytes.

## 8. Could NOT be performed in this environment (unchanged disclosure)

1. TalkBack / NVDA / JAWS manual passes — no device, no Windows host.
2. On-device OCR execution (ML Kit needs Android; Tesseract needs Windows)
   — **no real-device OCR or screen-reader test is claimed anywhere**.
3. Audible Android playback — §2 corrections are implemented and verified in
   code; the on-device procedure is ACCESSIBILITY-TESTING-REPORT.md §1B
   item 9, run via the new Settings → Test voice control.
4. Screenshots of the redesigned UI — requires real runners; not claimed.
5. Braille display output verification.

The 16-item acceptance matrix with per-item status and exact procedures is
`docs/ACCESSIBILITY-TESTING-REPORT.md` §1B.
