# Capability matrix — Tobi Assistant (TA-MASTER-003)

Maintained continuously as the master directive is executed. Every row states
what is **actually in the repository**, how it is verified, and what is still
open. Status vocabulary:

| Status | Meaning |
| --- | --- |
| **Implemented — tested** | Code in repo, automated tests on every platform that has the module, builds green. |
| **Test candidate** | Implemented and unit-tested, but **not yet accepted on a physical device** by the owner; not production-ready. |
| **Evaluated — deferred** | A written decision exists (document linked); nothing shipped. |
| **Not implemented** | Nothing in the repository. |

Rule applied throughout: *automated tests and green CI prove the decision
logic, never the lived experience.* Nothing here is declared a replacement
for JAWS or TalkBack.

Platforms: **W** = Windows (WPF/.NET 8), **A** = Android (Kotlin/Compose),
**macOS/iOS** = designed-for later, no code.

## Modules

| Module | Scope | W | A | Verification | Notes |
| --- | --- | --- | --- | --- | --- |
| Tobi Core | Platform-neutral domain (layout engine v2, OCR merge, hybrid layout, screen-reader core, speech chunker) | ✅ | ✅ | .NET 129/129, Kotlin JVM twin suite | C# originals mirrored by Kotlin twins; same cases both sides |
| Reader | PDF/image import, OCR, native + OCR hybrid reading, search, bookmarks, TTS with watchdog, export | ✅ tested | ✅ tested | unit + fixture tests; perf harness in CI | On-device OCR acceptance rows still open (§1C of testing report) |
| Screen — Windows (TA-002, hardened 0.2.1, extended for 0.3.0) | System-wide UIA screen reader: focus reading, window + **foreground application** announcements, heading/link/control/**table** navigation, **review cursor** (word/character/line/paragraph), **controls list**, **open-windows list with switching**, **notification announcements** (opt-in), Say-All, customizable hotkeys, punctuation/verbosity, optional echo, mute/exit, **notification-area recovery menu**, **background operation**, **selectable start-up**; fail-closed protected-field handling | **Test candidate** | n/a | 22 + 12 + 20 core tests; adapter compiles, 0 warnings | No physical-device pass yet (rows W1–W15, R1–R20). Landmarks not mapped (managed UIA has no landmark property). No UIAccess, no secure desktop, unsigned build |
| Screen — Android (TA-003, extended for 0.3.0) | AccessibilityService: focus/hover reading, window + **policy-checked notification announcements** (opt-in), **customizable gestures** (6 gestures, 23 actions, reserved mute/stop/activate), **review cursor** (word/character), **table navigation**, Say-All, optional echo, mute, **two-step stop (`disableSelf`)** | n/a | **Test candidate** | 22 + 20 core tests + 4 service-detection tests | On/off in Android settings or by the two-step stop gesture; TalkBack never disabled. Device rows A1–A11, R5–R10, R16–R19 open |
| Braille (TA-004) | UEB Grade 1 + 8-dot computer Braille translator (forward/back), Unicode Braille I/O, BRF/PEF export, batch conversion, six-key editor, learning module; optional liblouis adapter (Grade 2, math) | **Test candidate** | **Test candidate** | 17 .NET + 16 Kotlin tests incl. cell-for-cell parity with a 107-string liblouis corpus | No physical display, no Braille-reader trial; contracted Braille and ɛ/ɔ need liblouis / a Ghanaian table (`docs/BRAILLE-EVALUATION.md`) |
| Braille hardware (TA-005) | `IBrailleDisplay`, `SimulatedBrailleDisplay`, display router (window, cursor, routing/dot keys) | Implemented (simulated) | Implemented (core) | 3 + 3 router tests | No physical adapter yet — no compatibility claimed |
| Voice (TA-006, corrected 0.2.1) | Fixed offline command registry (27 commands), push-to-talk (hold only; **release ends capture**, 30 s limit, lifecycle cancel, stale-callback protection), sensitive-action confirmation **bound to the open document**, **clock-based expiry**, **bulk deletion by voice disabled**, document/external text never parsed as commands, ducking of Tobi's own speech, Android **on-device recogniser only** | **Test candidate** | **Test candidate** | 36 .NET + 34 Kotlin tests (engine, session race, policy) | No microphone run yet on any device (`docs/VOICE-COMMANDS.md` §5); Android needs Android 12+ with the offline speech model; Android adds a runtime-requested microphone permission |
| Windows interface (UI corrections in 0.3.0) | Accessible date pickers with validated, inclusive reading-date filters in their own wrapping row; three-state collapsible navigation (expanded / compact / hidden, Ctrl+B, remembered, announced); collapsible playback and Original-view page controls; distraction-free reading; Original view follows the reading page and distinguishes manual browsing; fit-to-width; font scale applied; window fits 1080p at 200 % scaling | **Test candidate** | n/a | 11 .NET + 11 Kotlin twin tests (date ranges, page following, sidebar states) + the Windows render harness in CI (real WPF layout on a Windows 11 runner, offscreen) | Offscreen renders only — no keyboard, mouse, Narrator/NVDA session or audible speech yet (rows W21–W30, `docs/WINDOWS-UI-CORRECTIONS.md`) |
| Vision (TA-007) | User-initiated local image description | Not implemented | Not implemented | — | **Evaluated — deferred**: a meaningful describer needs an on-device vision model (ML Kit image labelling / a small captioning model); adding the dependency and validating its output for the pilot user is the next step after the test candidate is accepted |
| Learn (TA-008) | Document formats: DOCX, XLSX, PPTX, HTML, EPUB, TXT/MD extracted with roles (heading / list item / table row) and imported on both platforms | **Test candidate** | **Test candidate** | 7 .NET + 7 Kotlin fixture tests | Legacy .doc/.xls/.ppt, comments, footnotes, DRM EPUB not read; no tutoring/STEM modules yet (`docs/FORMATS-AND-ACCESS.md`) |
| Work & Connect (TA-009) | Productivity tools | Not implemented | Not implemented | — | Not started; candidates agreed with the pilot user first (calculator, document compare, extractive summary) |
| Navigate (TA-010) | Wayfinding | Not implemented | Not implemented | — | Not started; needs sensors/maps and outdoor testing — outside this milestone |
| Access & Education (TA-011) | Low vision: Android camera magnifier (zoom 1×–5×, invert, grayscale, torch, camera switch) | Not implemented | **Test candidate** | compiled; no automated UI test | Education Edition and Ghanaian language/Braille tables not implemented |
| macOS / iOS (TA-012) | Architecture only | — | — | — | `docs/PLATFORM-EXPANSION.md`: portability table, hard constraints, suggested order; **no code** |

## Cross-cutting requirements

| Requirement | Status | Evidence |
| --- | --- | --- |
| Essential accessibility offline | Implemented — tested | No INTERNET permission in the Android manifest (verified with `aapt dump badging`); Windows has no network code |
| Passwords / protected fields never spoken | Implemented — tested | `password_*` tests on both cores; adapters never fetch the value |
| No raw keystroke recording | Implemented — tested | Echo is per-event and discarded; default off; no persistence path exists |
| Consent before background screen reading | Implemented | Windows checkbox (default off) · Android system settings only |
| Emergency mute / exit | Implemented | Windows Ctrl+Alt+M / Ctrl+Alt+X · Android stop / mute gestures; failed chord registrations are spoken |
| TalkBack / NVDA / JAWS coexistence | Implemented (code-audited) | Detection + warning; never reconfigures another reader |
| Dependency licences verified | Implemented | `docs/DEPENDENCIES-LICENSES.md`; CI advisory audit |
| Clear mic/camera/location controls | Implemented | Camera: requested when Scan and Read is used. Microphone: requested only when the talk button is first held; open only while held (TA-006). No location permission. |
| Secure updates / rollback | Partial | GitHub Releases with SHA-256 manifests; no in-app updater yet |
| Real-device acceptance | **OPEN** | `docs/ACCESSIBILITY-TESTING-REPORT.md` §1C (TA-001B) and §1D (Tobi Screen) |

## Milestone log

| Date | Milestone | Commit | Tests | Release |
| --- | --- | --- | --- | --- |
| 2027-01-01 | TA-001 pilot | `f6ca236` | — | v0.1.0 |
| 2027-01-01 | TA-001A review round | `f062490` | — | v0.1.1 |
| 2027-01-02 | TA-001A second round | `76c1ac6` | 68 .NET / 48 JVM | v0.1.2 |
| 2027-01-02 | TA-001B pilot-defect corrections | `219c318` | 107 .NET / 65 JVM | v0.1.3 (test candidate) |
| 2027-01-02 | TA-002/TA-003 Tobi Screen (Milestone A) | `8d1f4bc` | 129 .NET / 91 JVM | test candidate in next pre-release |
| 2027-01-02 | TA-004/TA-005 Braille (Milestone B) | `030ed00` |
| 2027-01-02 | TA-006 Tobi Voice (Milestone C) | `17cbb47` | 163 .NET / 114 JVM | test candidate in next pre-release |
| 2027-01-02 | TA-008/TA-011 formats + magnifier (Milestone D) | `4a712f8` | 170 .NET / 121 JVM | test candidate in next pre-release | 146+ .NET / Android JVM suite | test candidate in next pre-release |
| 2027-01-02 | **v0.2.0 pre-release (test candidate)** | `24da3ab` (tag `v0.2.0`) | 170 .NET / 121 JVM | published, 5 assets verified |
| 2027-01-02 | TA-MASTER-004 P1 screen-reader extensions: review cursor, table navigation, controls/windows lists, notification announcements, background operation, customizable gestures, two-step stop | `253b076` | 225 .NET / 169 JVM | included in v0.3.0 (test candidate) |
| 2027-01-02 | Windows interface corrections: date pickers and reading-date filters, collapsible navigation, collapsible reader controls and distraction-free reading, Original view follows the reading page, responsive layout down to 940 × 480, render harness in CI | `52c1957`…`4e765a1` | 236 .NET / 180 JVM | included in v0.3.0 (test candidate) |
| 2027-01-02 | **v0.3.0 pre-release (test candidate)** — TA-MASTER-004 P1 screen-reader extensions + Windows interface corrections | `a7a822b` (tag `v0.3.0`) | 236 .NET / 180 JVM + 238 render checks | published as a pre-release, 4 files + sums verified (`docs/RELEASE-NOTES-0.3.0.md`) |
| 2027-01-02 | TA-MASTER-004 P0 corrections: push-to-talk release ends capture, clock-based expiry, confirmations bound to the open document, bulk deletion by voice disabled, fail-closed protected fields, on-device Android recognition only | tag `v0.2.1` | 205 .NET / 149 JVM | **v0.2.1 corrected test candidate** (`docs/RELEASE-NOTES-0.2.1.md`) |

### Incremental P4 document intelligence candidate

The Document insights command on both readers provides offline term-ranked
source excerpts with page/paragraph navigation, explicit OCR-confidence and
missing-extraction counts, and sampled page openings. It is not a generative
AI model, a semantic answer, or a complete legal summary. C# and Kotlin core
tests and platform builds are the engineering gates; physical screen-reader
acceptance remains open. Vision scene recognition, tutor generation,
contract comparison, other P4–P7 functionality and platform expansion still
remain.

### Incremental P3 visual appearance candidate

Original view on both platforms offers bounded local pixel sampling with
orientation, dimensions, broad palette and near-black/near-white sample
percentages. The spoken/shown report is explicitly measurement only. It is
not a semantic image caption, scene or object recognition, currency
identification, or navigation tool. Actual model-backed Vision and physical
device acceptance remain outstanding.
