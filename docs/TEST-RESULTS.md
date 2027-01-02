# Automated test results — Tobi Assistant 0.1.3 (TA-001B), 0.2.0 (TA-MASTER-003) and 0.2.1 (TA-MASTER-004 P0)

**0.2.1 (v0.2.1, corrected test candidate) final numbers:** .NET 205 passed / 1 skipped (liblouis adapter skips itself without liblouis), Android 149/149, lint 0 errors (65 warnings / 5 information = baseline), Windows 0 warnings. APK 58 740 755 B, SHA-256 `0fccdb9ccf4a3e1225b48f98a6510ab45456d0b905b1a35f82f27409ff7eeb82`, versionCode 6, signer cert `d829c849…bac4` (official key), permissions `CAMERA` + `RECORD_AUDIO` (+ the app-private androidx `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, as in 0.2.0).

## 0.2.1 — TA-MASTER-004 P0 corrections (2 January 2027)

Executed after the last source edit, from the repository root. Quoted from the actual runs (`dotnet test`, `gradle :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease`, `dotnet build -c Release -p:EnableWindowsTargeting=true`).

| Area | Added / changed tests | Result |
| --- | --- | --- |
| Push-to-talk session (shared core, .NET + Kotlin twin) | 12 + 12: release ends capture, finalising window → partial / nothing heard, 30 s capture limit, cancel ignores late callbacks, superseded session, duplicate error, idle callbacks ignored, lifecycle cancel, final kept while held, blank noise, timed-out session rejects its own callbacks, **race test** (300 rounds × 8 threads calling final/tick/error/cancel concurrently → exactly one outcome) | PASSED |
| Confirmation gate / engine (.NET + Kotlin twin) | 14 + 15: expiry at 29 999 ms vs 30 001 ms on a monotonic clock with 10 utterances in between, delayed yes, binding to the open document, context change invalidates, `InvalidateConfirmation`, no-document case, bulk deletion disabled (4 phrases), pending blocks other commands, clean yes (6 forms) / clean no (7 forms) / ambiguous replies never confirm (6 forms), `IsConfirmationValidFor`, document/external text rejected, help text | PASSED |
| Protected-field policy / focus guard (.NET + Kotlin twin) | 6 + 8: `Decide` theory (unknown = protected), nothing allowed before a Safe observation, echo only for the focused control, unmapped focus fails closed, same id re-observed as Unknown, known password, stale text event, reset | PASSED |
| Existing formatter tests (echo refuses any `IsPassword` node) | unchanged | PASSED |
| Windows app | compiles against the new engine API; 0 warnings | PASSED (build only — no Windows run) |
| Android app | compiles; `aapt dump badging`: versionCode 6, `0.2.1`, CAMERA + RECORD_AUDIO; `apksigner verify`: official cert | PASSED (build only — no device run) |

**Not performed:** every manual acceptance row (V1–V17, W12–W15) — the microphone, recogniser, keyboard-hook and focus paths have never been exercised on hardware.

## 0.3.0 work in progress — TA-MASTER-004 P1 screen-reader extensions (2 January 2027)

| Area | Tests | Result |
| --- | --- | --- |
| Review cursor (.NET + Kotlin twin) | 6 + 6: lines/paragraphs with CRLF, word numbering and movement, word review never crosses lines, line review with line numbers, character review keeps surrogate pairs together and names capitals, paragraph movement, empty text and edges | PASSED |
| Table navigation (.NET + Kotlin twin) | 3 + 3: cell/row/column moves with and without wrapping, merged-cell spans, one-based announcements with extents | PASSED |
| Gesture bindings (.NET + Kotlin twin) | 5 + 5: defaults validate, emergency gestures cannot be re-bound, re-binding swaps, unknown actions/controls refused, saved maps round-trip and never load reserved controls | PASSED |
| Notification policy (.NET + Kotlin twin) | 3 + 3: own/private/chatter/empty/duplicate verdict, truncation to one line, 10 s duplicate window with bounded memory | PASSED |
| Window list (.NET + Kotlin twin) | 2 + 2: starts at the focused window, moves to edges, empty and untitled lists | PASSED |
| Totals after P1 | .NET **225 passed / 1 skipped**; Android **169 passed / 0 failed**; lint **0 errors** (65 warnings / 5 information, baseline); Windows build 0 warnings | see run below |

**Not performed:** rows R1–R20 (`docs/SCREEN-READER-EVALUATION.md` §10).

## 0.3.0 work in progress — Windows interface corrections (2 January 2027)

Executed on the GitHub-hosted Windows 11 runner (build 26100) for commit
`75c1318` (`Windows CI` run 53307973875). The render harness lays out the real
WPF windows offscreen and renders them with the software renderer; its full
output is `docs/WINDOWS-UI-RENDERS-REPORT.md`.

| Area | Tests | Result |
| --- | --- | --- |
| Date ranges (.NET + Kotlin twin) | 3 + 3: reversed / open / one-sided ranges, exact message text in two cultures, inclusive end to the last millisecond, query boundaries | PASSED |
| Page following (.NET + Kotlin twin) | 7 + 7: follow, manual browsing detaches, reading returning re-attaches, browsing to the reading page re-attaches, return / enabling follow, follow off, clamping | PASSED |
| Sidebar states (.NET + Kotlin twin) | 1 + 1: cycle and parse | PASSED |
| Totals | .NET **236 passed / 1 skipped** (liblouis adapter skips itself without liblouis); Android **180 passed / 0 failed**; lint **0 errors** (65 warnings / 5 information, baseline); Windows build **0 warnings** | see below |
| Windows UI regression renders (real WPF layout, offscreen) | **238 checks passed, 0 failed**, 30 renders: documents at 940 × 600 / 940 × 480 / 1280 × 860 / 1920 × 1080, 150 % and 200 % font, 200 % density, dark and high contrast, typed dates, reversed range, a 31-document library; navigation expanded / compact / hidden at two sizes; reader following / detached / panels collapsed / distraction-free / minimum size / high contrast | PASSED |

**Not performed:** every interactive row W21–W30 (`docs/SCREEN-READER-EVALUATION.md` §11) — no keyboard, mouse, screen reader, audio device or physical display was involved; see `docs/WINDOWS-UI-CORRECTIONS.md`.

**0.2.0 (v0.2.0, test candidate) final numbers:** .NET 170 passed / 1 skipped (liblouis adapter skips itself without liblouis), Android 121/121, lint 0 errors (65 warnings / 5 information = 0.1.3 baseline), Windows 0 warnings. The 0.2.0 APK: 58 737 803 B, SHA-256 `31bf75a55e55ef0edf1d05703ea84e0191432bc6fc56acdc5c7a3bc83a6cd3f1`, versionCode 5, signer cert `d829c849…bac4` (official key), permissions `CAMERA` + `RECORD_AUDIO` only.

## Milestone A — Tobi Screen (TA-002 / TA-003), 2 January 2027 (post-v0.1.3, unreleased)

Executed in the same build environment after the screen-reader work landed.
Quoted from the actual runs.

| Check | Result |
| --- | --- |
| .NET Core unit tests (`dotnet test core/dotnet/TobiAssistant.Core.Tests`) | **129/129 PASSED** (+22 screen-reader core cases) |
| Android JVM unit tests (`:app:testReleaseUnitTest`) | **91/91 PASSED** across 14 classes (+26: the 22-case Kotlin twin of the screen-reader core + 4 on/off-detection cases) |
| Android lint (`:app:lintRelease`) | **PASSED, 0 errors** (65 warnings, 5 information — identical to the 0.1.3 baseline) |
| Android release build (`:app:assembleRelease`) | **PASSED** — APK 58 616 183 B, SHA-256 `a50dac87d47bfe3b51425a32c697b0b7611c2fe1dc936f4ccebbcda0ddccd086`, signer cert `d829c849…bac4` (the official key — unchanged from v0.1.0–v0.1.3); permissions: `CAMERA` only |
| Windows build (`dotnet build apps/windows/src/TobiAssistant -c Release`) | **PASSED, 0 warnings, 0 errors** (UI Automation adapter compiled against the real assemblies) |

**Not performed (see ACCESSIBILITY-TESTING-REPORT §1D):** running Tobi Screen on a
physical Windows PC or Android phone. The adapters are compiled and the
decision core is unit-tested; the lived behaviour is unverified.


All commands were executed in the release build environment on 2 January
2027 (2-core Linux sandbox, Debian, 8 GB RAM; .NET SDK 8.0.428, Temurin JDK
17, Gradle 8.9, AGP 8.5.2, Android SDK platform 34). Outputs are quoted from
the actual runs; nothing is simulated. Device-only acceptance rows are in
`docs/ACCESSIBILITY-TESTING-REPORT.md` §1C and are NOT claimed here.

## Milestone D — Document formats (TA-008) and magnifier (TA-011), 2 January 2027 (post-v0.1.3, unreleased)

| Check | Result |
| --- | --- |
| .NET Core unit tests | **170 PASSED, 1 SKIPPED** (7 new extractor cases over committed DOCX/XLSX/PPTX/HTML/EPUB/TXT fixtures: roles, sheets, slides, spine, warnings, pagination) |
| Android JVM unit tests | **121/121 PASSED** across 18 classes (7 new Kotlin twin cases on the same fixtures) |
| Android lint | **PASSED, 0 errors** (65 warnings, 5 information — baseline; no warnings in the new files) |
| Android release build | **PASSED** — APK 58 737 803 B, SHA-256 `bc9c671b19922c15f50ca47b4eb0d5d107122844ab67d4918686a40dea9864c4`, signer cert `d829c849…bac4` |
| Windows build | **PASSED, 0 warnings** (text-format import in the Open document flow; file dialog filter extended) |

**Not performed:** importing real Office files from the pilot user; using the magnifier on a phone. See `docs/FORMATS-AND-ACCESS.md` §4.

## Milestone C — Tobi Voice (TA-006), 2 January 2027 (post-v0.1.3, unreleased)

| Check | Result |
| --- | --- |
| .NET Core unit tests | **163 PASSED, 1 SKIPPED** (17 new Tobi Voice cases: phrase → command, arguments, sensitive confirmation flow, expiry, cancel, document/external text rejected, help) |
| Android JVM unit tests | **114/114 PASSED** across 17 classes (7 new Kotlin twin cases) |
| Android lint | **PASSED, 0 errors** (65 warnings, 5 information — baseline) |
| Android release build | **PASSED** — APK 58 700 011 B, SHA-256 `85cd20dfa09f6cd8964bae4994ed1219ad0ea4a41579719b8711cd4c364d258d`, signer cert `d829c849…bac4`; permissions now `CAMERA` + `RECORD_AUDIO` (microphone requested only when the talk button is first held) |
| Windows build | **PASSED, 0 warnings** (System.Speech push-to-talk adapter, "Hold to talk (F9)" control, intent execution in the shell and reader) |

**Not performed:** recognition on a real microphone/recogniser; see `docs/VOICE-COMMANDS.md` §5.

## Milestone B — Braille (TA-004 / TA-005), 2 January 2027 (post-v0.1.3, unreleased)

| Check | Result |
| --- | --- |
| .NET Core unit tests | **146 PASSED, 1 SKIPPED** (17 new Braille cases: 107-string liblouis reference corpus matched cell-for-cell, UEB mechanics, back-translation, computer Braille, BRF/PEF, six-key editor, tutor, simulated display and router) |
| `LiblouisAdapterTests` | Run **for real** in the build environment with `TOBI_LIBLOUIS` pointing at a locally built liblouis (`f1aacd8`, LGPL-2.1+): Grade 2 translation shorter than Grade 1 and round-trips; Grade 1 output identical to the built-in translator. On machines without liblouis the test reports itself as **skipped** (143 passed / 1 skipped) — it is never counted as passed. |
| Android JVM unit tests | **107/107 PASSED** across 16 classes (16 new Braille cases: the Kotlin twin of the corpus parity and all behaviour tests) |
| Android lint | **PASSED, 0 errors** (65 warnings, 5 information — identical to the 0.1.3 baseline) |
| Android release build | **PASSED** — APK 58 677 743 B, SHA-256 `07ccc8365dde8e63bd7a8c5f57210e28f682bc089aa36c98a1891891082dcad8`, signer cert `d829c849…bac4` (official key) |
| Windows build | **PASSED, 0 warnings, 0 errors** (new Braille view with six-key Perkins input, BRF/PEF export, batch conversion, learning tab, simulated 20-cell display) |

**Not performed:** use with a physical refreshable Braille display, a Braille
reader's trial, embosser output verification. See `docs/BRAILLE-EVALUATION.md`.

## 1. .NET Core unit tests — 106/106 PASSED

```
dotnet test core/dotnet/TobiAssistant.Core.Tests/TobiAssistant.Core.Tests.csproj -c Release
Passed!  - Failed: 0, Passed: 106, Skipped: 0, Total: 106
```

New in 0.1.3 (TA-001B **[P0-01]**, **[P0-03]**, **[P0-06]**):

| Area | Tests | Verify |
| --- | --- | --- |
| Marker grammar | 30 theory cases | multi-digit ("12.", "9999."), bracketed "1)", multi-level "2.1"/"1.2.3", nested "10(a)"/"5(1)(ii)", alphabetic "a."/"bb.", roman "i."/"iv."/"iii."/"xiv." (subtractive validation), parenthesized "(a)/(12)/(iii)"; REJECTS citation abbreviations ("s. 5 (1)", "no. 4"), wrapped decimals ("12.5 per cent"), wrapped citations ("5(1) of the Act"), invalid roman ("mix.", "ivx."), plain years and mid-sentence numbers |
| Clause grouping | 3 | clauses split BEFORE grouping (uniform spacing, no indents); next clause splits even when the previous clause wrapped mid-sentence; hanging-indent continuations stay inside their clause |
| Structure separation | 3 | centered headings/titles form own blocks (tight spacing merges, vertical break separates); party identification rows always separate; wrapped citations never become clauses |
| Conservative hyphenation | 3 | hyphen preserved exactly, no space injected into identifiers ("GH-SC citation"), spaced dash joins with a space — no character is ever added or removed |
| Court fixture [P0-06] | 1 | `legal_court.pdf` (owner-screenshot structure): heading block ordered, party rows separate, clauses 1, 2, 3, 10, 11, 12 + (a)(b)(c)(i)(ii) each own list item with continuations inside; names/dates/amounts character-exact; reading order asserted |
| Hybrid encoding [P0-03] | 2 | `EncodeHybrid` blocks include image-only OCR content (duplicates dropped, adjacent lines grouped, distant lines separate); native + image lines both carry coordinates |
| Regression (0.1.2/0.1.1) | 64 | multicolumn/table/slides/legal/broken-layer fixtures, segmentation, search, round-trips, twins — all unchanged-passing (two hyphenation tests updated to the new conservative spec, per P0-01) |

## 2. Android JVM unit tests — **65/65 PASSED**

```
./gradlew :app:testReleaseUnitTest
Result — HTML report counters: 65 passed, 0 failed, 0 ignored.
```

New in 0.1.3: the Kotlin twins of every engine test above (marker grammar,
clause grouping, hanging indents, centered/party separation, conservative
hyphenation, `court_structure_reconstructs_exactly` mirroring the
`legal_court.pdf` fixture), `SpeechChunkerTest` (long legal sentences chunk
under the engine limit with content preserved exactly; chunked utterance ids
parse back to sentence indexes) and `PageLayoutJsonHybridTest` (the hybrid
reader defect fix), plus the full 0.1.2 regression suite.

## 3. Android lint — **PASSED, 0 errors**

`lintRelease` with `abortOnError = true` and ContentDescription /
ClickableViewAccessibility / LabelFor fatal. The final release build (`BUILD SUCCESSFUL in 16m 54s` for tests + lint + assembleRelease) reports **0 errors, 0 accessibility findings**; the remaining warnings are the same cosmetic categories as 0.1.2 (UnusedResources, GradleDependency suggestions, PluralsCandidate, AutoboxingStateCreation, icon duplicates, one TrustAll inside bundled ML Kit bytecode).

## 4. Windows build — PASSED, 0 warnings

```
dotnet build apps/windows/src/TobiAssistant/TobiAssistant.csproj -c Release -r win-x64
Build succeeded. 0 Warning(s). 0 Error(s).
```

## 5. Schema migration + 10,000-record performance — unchanged, re-run in CI

No schema change in 0.1.3 (v3 stands). `dotnet run --project tests/perf -c
Release` (12/12 migration checks; 10,000 documents × 5 pages, all queries
< 24 ms p95) runs in the Windows CI workflow on every push and tag.

## 6. Regression fixtures — regenerated and versioned

`tests/fixtures/legal_court.pdf` added (P0-06; fictional parties, owner's
screenshot structure). Ground truth: `tests/fixtures/GROUND-TRUTH.md`.
All other fixtures regenerated byte-compatible; the 0.1.2 expectations
still pass.

## 7. Security — audited in CI

Enforced dependency vulnerability audits (NuGet + GitHub Advisory; Gradle
resolved-version audit with the Bouncy Castle 1.87 constraint) run on every
push and tag.

## 8. Could NOT be performed in this environment (unchanged disclosure)

No Android device and no Windows host exist in the build environment:

1. Audible Android playback — male or female voice (P0-06 items 8/9).
2. On-device OCR acceptance over the fixtures (item 4) and real-device
   import/cancel (item 7).
3. TalkBack / NVDA / JAWS manual passes (item 12).
4. Offline (airplane-mode) reading (item 10) and the v0.1.2 → v0.1.3
   upgrade test (item 13).
5. Screenshots of the UI.

The exact procedures are `docs/ACCESSIBILITY-TESTING-REPORT.md` §1C.
**Nothing unperformed is represented as passed; the release is a test
candidate until the device rows pass.**
