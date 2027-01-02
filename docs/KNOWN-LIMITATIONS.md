# Known limitations — Tobi Assistant 0.1.1 (TA-001A)

Everything below is a conscious, documented decision. The app contains **no
stub buttons** for anything on this list. Items fixed by the TA-001A review
are marked accordingly.


## Second-round notes (0.1.2, TA-001A §1–§5)

1. Table pages are read ROW-MAJOR with cell boundaries preserved (cells are
   never joined), but Tobi does not yet expose true table STRUCTURE (rows/
   columns as navigation objects). A table with a long-text column may, in
   rare layouts, be mistaken for columns and read column-major; the guard
   requires >= 25 average characters per band before splitting.
2. Letterspaced display headings (tracking-expanded text) can gain spurious
   spaces; the adaptive gap analysis handles justified text and normal
   kerning, not extreme tracking.
3. Original-view highlighting requires reliable line coordinates: it is
   available for layout-engine pages and OCR pages, but pages whose geometry
   was lost before 0.1.2 show the page without an overlay (announced
   behaviour, never a wrong highlight).
4. Windows full-text search uses FTS5 when the bundled SQLite provides it
   (verified in `tests/perf`); on builds without FTS5 it falls back to
   LIKE scanning, which is documented and still functional.
5. Reprocess relocates bookmarks by exact sentence text (same page first,
   then document-wide). When the exact sentence no longer exists, the
   bookmark moves to its PAGE and the downgrade is reported.
6. §2 of the review: audible on-device playback could not be verified in the
   build environment (no Android hardware). All mandatory corrections are
   implemented; the manual procedure is ACCESSIBILITY-TESTING-REPORT.md §1B
   item 9, and Settings > Test voice performs the check on-device.

## Not yet implemented (roadmap: docs/ROADMAP.md)

1. **Tobi AI, Tobi Vision, Tobi Study, Tobi Voice, Tobi Screen** — no AI,
   image-description, voice-command or screen-reading features exist yet.
   The AI provider contract is specified (`core/contracts` §8) but
   unimplemented.
2. **Camera capture on Windows** — file import only this release.
3. **Batch conversion** — one document at a time.
4. **Braille display testing** — not performed.
5. Windows binaries are **not code-signed**; SmartScreen shows "unknown
   publisher" on first run ("More info" → "Run anyway"). A code-signing
   certificate is recommended before public distribution.

## Recognition and behaviour notes

6. OCR accuracy depends on input quality. **Fixed in 0.1.1:** pages whose
   recognition confidence is low are flagged in the database and announced
   by the reader when reached; imports summarize how many pages were
   unreadable, empty or low-confidence. Uncertain recognition is never
   silently presented as reliable text.
7. **English-only** OCR in the pilot (ML Kit Latin; Tesseract `eng` fast).
8. **Fixed in 0.1.1 (P1-13):** photos that recognize almost nothing are
   retried at 90°/180°/270° and the best pass is kept; Windows additionally
   applies EXIF orientation. Strongly blurred or illegible input can still
   yield no text — such pages are stored and announced, never skipped.
9. **Fixed in 0.1.1 (P1-12):** password-protected PDFs are refused with an
   explicit spoken/shown message (opening them remains unsupported; remove
   the password first).
10. **Fixed in 0.1.1 (P0-1):** mixed-content PDF pages keep their native
    text and additionally recognize embedded image text, merged without
    duplicates. Merge is conservative: OCR lines already present in the
    native text are dropped, so rare OCR misreads of image text can be lost
    rather than duplicated.
11. Searchable-PDF export of native-text/hybrid pages reflows text (font
    and layout not preserved); scanned pages keep the original page image.
    The original file is never modified. **Fixed in 0.1.1 (P0-4):** the
    export embeds a Unicode font, so Ɛ, Ɔ, ¢, curly quotes etc. survive.
    Characters with no glyph in the bundled font (e.g. emoji) are
    transcribed and REPORTED — never silently dropped (P0-2).
12. **Fixed in 0.1.1 (P0-7):** Android speech engine errors stop playback
    at the failed sentence with an announcement; they are never counted as
    completed sentences. Pause/resume semantics on Android remain
    stop-and-restart (no reliable cross-engine pause API).
13. **Fixed in 0.1.1 (P1-9):** with offline-only voices enabled (default),
    network-dependent TTS voices are refused and an offline voice is
    substituted with an announcement; if none exists, the user is told how
    speech may fail. Windows System.Speech voices are installed locally and
    work offline by design.

## Platform behaviour differences

14. Windows dark theme applies to app chrome; Windows High Contrast defers
    to system colours.

## Testing gaps (see ACCESSIBILITY-TESTING-REPORT.md §2)

15. TalkBack and Windows screen-reader **manual device passes** and
    on-device OCR acceptance have not been performed — the acceptance gate
    before wider release. No claim of real-device testing is made anywhere.
16. The Android export font-embedding path compiles and is
    API-verified, but runtime PDF-reading of Android-produced exports is
    part of the pending on-device acceptance checklist (the .NET twin of
    the writer is fully round-trip tested with PdfPig).

## Scale limits (safety valves, not hard failures)

17. Images process at up to 2400 px long side; PDF render scale caps at 3×;
    search caps displayed results (200 Android / 50 Windows) for screen-reader
    navigability.
18. ML Kit sometimes reports no per-line confidence (−1); those pages
    cannot be flagged as low-confidence — only real confidence values
    (Tesseract always provides them) feed the P0-6 announcements.

## TA-001B (0.1.3) notes

19. **Bundled offline speech engines were evaluated and deliberately
    deferred** (docs/SPEECH-FALLBACK-EVALUATION.md): GPLv3 licensing
    (eSpeak NG, RHVoice) is a legal decision for Lightworld, and neural
    engines (Piper, 60–120 MB per voice) could not be performance-validated
    without hardware. The shipped fallback is the hardened system-engine
    layer: watchdog, honest failure states, install/repair flows. Deferred
    to TA-002 with an explicit acceptance gate.
20. **Voice gender depends on engine-reported metadata.** Windows
    System.Speech always reports it; many Android engines do not. On such
    engines the Male/Female chips show an honest "not available" state
    instead of simulating gender with pitch.
21. The v0.1.3 acceptance matrix (docs/ACCESSIBILITY-TESTING-REPORT.md §1C)
    still has open device rows: audible male/female playback, offline
    reading, scanned-legal OCR on device, TalkBack/NVDA/JAWS passes, and
    the 0.1.2 → 0.1.3 upgrade. **The release ships as a test candidate
    (pre-release) until the owner passes them.**
22. The engine's conservative hyphenation preserves every character but
    means a typeset word break ("inter-pretation") is spoken with a brief
    pause at the hyphen instead of being silently joined. Raw text always
    shows exactly what the document contains.

## Tobi Screen notes (TA-002 / TA-003, after 0.1.3)

23. **Tobi Screen is a test candidate, not a JAWS or TalkBack replacement.**
    The shared decision core is unit-tested on both platforms; the Windows
    UI Automation adapter and the Android AccessibilityService have **not been
    run on a physical device** (see `ACCESSIBILITY-TESTING-REPORT.md` §1D).
24. **Windows: no UIAccess, no Authenticode signature, no secure-desktop
    access** (deliberate — `SCREEN-READER-EVALUATION.md` §4). Elevated/UAC
    and lock-screen surfaces are intentionally not read. Signing is an open
    item for the owner (certificate required).
25. **Windows hotkeys use `RegisterHotKey`:** a chord already owned by another
    program is not available; Tobi reports the conflict in Settings and
    speaks it at start. The user can change every chord.
26. **Windows keyboard echo uses a low-level keyboard hook** while echo is
    on (default off); it never writes anything to disk. Some security
    software flags such hooks — this is expected and documented.
27. **Android Tobi Screen reads through the accessibility tree only** — no
    per-app scripts, no web-content injection; gesture set is fixed for this
    candidate. It requests touch-exploration mode while enabled, which
    changes how touches behave system-wide (same as TalkBack). Turning it off
    is always possible in Android settings.
28. **Windows notification reading and a Windows review cursor with
    character/word navigation are not implemented yet.**

## Braille notes (TA-004 / TA-005)

29. **Contracted (Grade 2) Braille is not built in.** Tobi's translator writes
    uncontracted English Grade 1 and 8-dot computer Braille. Grade 2, math
    (Nemeth/UEB math) and other languages come from liblouis, which is **not
    bundled** (LGPL-2.1+ — a licence decision for Lightworld; see
    `BRAILLE-EVALUATION.md`). When liblouis is present the Windows Braille view
    reports the tables it found.
30. **Ghanaian letters ɛ, ɔ, Ɛ, Ɔ and ₵ have no verified Braille cell.** They are
    reported as unmapped and left out — never given an invented pattern. A
    Ghanaian Braille authority table is needed (TA-011).
31. **No physical refreshable Braille display is supported yet.** The display
    contract, a simulated 20-cell display and the router are tested; a hardware
    adapter and device testing are pending. No compatibility with any product
    is claimed.
32. **Back-translation is Grade 1 only** and BRF/PEF pages are fixed at 40
    cells × 25 lines.

## Tobi Voice notes (TA-006)

33. **Voice commands are a fixed, offline phrase list** (27 commands, English
    only) — there is no wake word and no language model. Recognition quality
    is whatever the installed Windows/Android recogniser provides and has not
    been measured on a device. See `docs/VOICE-COMMANDS.md`.
34. **The Android app now requests the microphone permission** (needed for
    push-to-talk). It is requested only when the talk button is first held,
    the microphone is open only while the button is held, nothing is recorded,
    and the app still has no internet permission.
35. **0.2.1 corrections (TA-MASTER-004 P0), unit-tested but not yet tried on
    hardware:** releasing the talk button now ends microphone capture on both
    platforms (before 0.2.1 the Android `stopListening()` did nothing and
    Windows only changed the button state); confirmations expire by a monotonic
    clock after 30 s instead of after a count of commands; a delete
    confirmation is bound to the document that was open and is withdrawn when
    another document is opened; **deleting everything by voice is disabled**
    until the complete confirmation mechanism has been verified on a device;
    the Windows screen reader treats a control whose password status cannot be
    read as a password field and re-checks the focused control for every
    keystroke before echoing it; Android Tobi Voice uses only the **on-device**
    recogniser (Android 12+ with the offline speech model) and is unavailable
    otherwise — there is no network fallback. None of these paths has been
    exercised with a microphone yet (`docs/VOICE-COMMANDS.md` §5, rows V1–V17).
36. **0.3.0 screen-reader extensions (TA-MASTER-004 P1), unit-tested but not
    tried on hardware:** review cursor, table navigation, controls list,
    open-windows list, foreground-application announcements, notification
    announcements (opt-in), background operation with a notification-area
    menu, selectable start-up (Windows), customizable gestures and a
    two-step stop gesture (Android). Landmark navigation is **not**
    available on either platform (no adapter maps landmark regions). The
    Windows notification watcher depends on the taskbar's "New
    notification" button, which not every Windows version exposes; Settings
    reports when it is not found. Rows R1–R20 in
    `docs/SCREEN-READER-EVALUATION.md` §10 are open.

## Document formats and access notes (TA-008 / TA-011)

37. **Office and EPUB reading is text-only.** DOCX, XLSX, PPTX, HTML, EPUB
    and TXT are read with their structure (headings, list items, table rows);
    legacy `.doc/.xls/.ppt`, comments, footnotes, text boxes and images inside
    Office files, and DRM-protected EPUBs are not read. See
    `docs/FORMATS-AND-ACCESS.md`.
38. **The magnifier is Android-only** and has no freeze-frame; Windows users
    should use the built-in Windows Magnifier.
39. **No Education Edition and no Ghanaian language packs** yet (TA-011).

## Windows interface notes (UI corrections in 0.3.0)

40. **The Windows interface corrections were verified by offscreen renders,
    not in an interactive session.** The regression harness lays out the real
    WPF windows on a GitHub-hosted Windows 11 runner (build 26100) and renders
    them with the software renderer: no window is shown, there is no audio
    device, and nothing is clicked with a mouse or a keyboard. It proves
    layout, sizes, visibility, accessible names and the state logic at
    several window sizes, font scales, a 200 % pixel density and the
    dark/high-contrast themes; it does **not** prove how the controls feel
    with Narrator, NVDA or JAWS, how a real GPU driver rasterises them, or
    how a high-contrast *system* theme (Windows' own colours) interacts with
    the app's high-contrast theme. `docs/WINDOWS-UI-CORRECTIONS.md` lists the
    exact checks and renders.
41. **Display scaling was tested as layout, not on a scaled display.** The
    harness renders the 1280 × 860 layout at 200 % pixel density and at
    150 % / 200 % font scale; it cannot observe a real monitor's DPI
    negotiation, per-monitor DPI changes when a window is dragged between
    screens, or Windows' text-scaling setting.
42. **Speech was never started inside the render harness.** The checks that
    "collapsing a panel does not change speech playback" compare the speaker
    state before and after (not reading, not paused) — the real behaviour
    during audible reading must be confirmed on a PC with speakers (row W21
    in `docs/SCREEN-READER-EVALUATION.md` §10).
43. **The reading-position fix is covered by the page-follow policy tests
    and by the harness (voice command "go to page two" moves the reading
    position and the Original view follows), but not by listening to a
    spoken page transition**; the sentence-start callback that moves the view
    was exercised through that command, not through live synthesis.
44. **At the minimum window size (940 × 480) the Documents page scrolls as a
    whole** when the reading dates are shown; the list keeps one full row.
    Hiding the dates or narrowing the navigation gives the list more room.
