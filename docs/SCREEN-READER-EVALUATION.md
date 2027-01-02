# Tobi Screen — TA-002 (Windows) and TA-003 (Android) engineering evaluation

Status: **implemented as a test candidate; NOT accepted as a JAWS or TalkBack
replacement.** Everything in §1–§5 is code-audited and covered by the
automated tests named in §6. Nothing in this document has been exercised on a
physical device or with a blind end user yet (§7 lists the exact manual
procedure that is still owed).

## 1. Architecture (identical decisions on both platforms)

```
┌──────────────────────────────┐        ┌──────────────────────────────────┐
│ Windows adapter              │        │ Android adapter                  │
│ TobiScreenService            │        │ TobiAccessibilityService         │
│ UI Automation (UIA) client   │        │ AccessibilityService             │
│ RegisterHotKey + WH_KEYBOARD │        │ touch-exploration + gestures     │
│ _LL (echo only)              │        │                                  │
└──────────────┬───────────────┘        └───────────────┬──────────────────┘
               │  AccessibilityNode tree / events        │
┌──────────────▼────────────────────────────────────────▼──────────────────┐
│ Platform-neutral core — core/dotnet/TobiAssistant.Core/Screen            │
│ (Kotlin twin: domain/screen/ScreenReaderCore.kt)                        │
│   ScreenReaderFormatter  what to say (verbosity, punctuation, passwords) │
│   SpeechScheduler        when to say it (priority, preemption, dedup)    │
│   VirtualNavigator       where to go next (headings, links, forms, all)  │
└──────────────────────────────────────────────────────────────────────────┘
               │  IScreenSpeech.Speak(text, interrupt) / Stop()
        ┌──────┴─────────────────┐        ┌──────────────────┐
        │ Windows SpeakerService │        │ Android TobiSpeaker│
        │ (System.Speech)        │        │ (android.speech.tts)│
        └────────────────────────┘        └──────────────────┘
```

The adapters only *collect* information and *deliver* speech. Every policy —
what is spoken for a focused control, whether a password is ever pronounced,
which announcement wins, whether a repeated one is dropped — is made by the
shared core, so the same unit tests prove the same behaviour on both
platforms. Speech synthesis itself is replaceable through `IScreenSpeech`.

## 2. What Tobi Screen does (code-audited)

| Capability | Windows (TA-002) | Android (TA-003) |
| --- | --- | --- |
| Focused-control reading | UIA `AutomationFocusChangedEvent` → `DescribeFocus` | `TYPE_VIEW_FOCUSED` / `TYPE_VIEW_HOVER_ENTER` → `DescribeFocus` |
| Role, name, state, position | Yes (`RoleName`, checked/selected, "item 3 of 12", heading level, shortcut) | Yes (same formatter, `collectionItemInfo` for position) |
| Password protection | `IsPasswordProperty` → value never fetched, never spoken, never echoed | `isPassword` → text never copied into the node, never spoken, never echoed |
| Window announcements | `WindowOpened/Closed` events, dialogs named as dialogs | `TYPE_WINDOW_STATE_CHANGED`, app label + window title |
| Notifications | Not implemented (see §5) | `TYPE_NOTIFICATION_STATE_CHANGED`, Tobi's own notifications skipped |
| Keyboard echo (optional) | `WH_KEYBOARD_LL`, per-key, default **Off** | `TYPE_VIEW_TEXT_CHANGED`, per-edit, default **Off** |
| Punctuation modes | None / Some / All (`Ctrl+Alt+P`) | None / Some / All (Settings) |
| Verbosity | Short / Medium / Long (`Ctrl+Alt+V`) | Short / Medium / Long (Settings) |
| Virtual navigation | Next/previous heading, link, form control; headings list | Swipe right/left = heading; right-then-left = link; up/down = next item |
| Continuous reading | `Ctrl+Alt+R` reads the focused window (`ReadAll`, 4 000-character cap) | Swipe up-then-down reads the current window |
| Interruption & priority | `SpeechScheduler` — Critical > Focus > Normal > Low; equal priority queues; Low dropped while busy; repeats dropped | identical |
| Deduplication | 3rd identical announcement within 6 scheduler ticks is dropped | identical |
| Emergency controls | `Ctrl+Alt+M` mute/resume, `Ctrl+Alt+X` stop — always registered while active | Swipe down-then-up stops speech, swipe left-then-right mutes |
| Mouse reading | Optional (default **off**) `AutomationElement.FromPoint` on a timer | Touch exploration (`TYPE_VIEW_HOVER_ENTER`) |
| Consent | Runs only after the "Tobi Screen" checkbox in Settings; off by default | Enabled only in Android's accessibility settings; Tobi never enables itself |
| Coexistence | Warns at start when `SPI_GETSCREENREADER` indicates another screen reader | Announces when TalkBack is also enabled; never disables TalkBack |

## 3. Security and privacy decisions

| Requirement | Implementation |
| --- | --- |
| No persistent raw keystroke recording | Echo (`EchoKey` / `TYPE_VIEW_TEXT_CHANGED`) converts one key event to a character or word, speaks it, and discards it. The only in-memory state is the half-typed current word, cleared on focus change and after it is spoken. Nothing is written to disk, logs or analytics. Echo is **off by default**. |
| Protected fields | Password state is read from the platform (`IsPassword`); the value is never requested. Tested at every verbosity level (`ScreenReaderCoreTests.password_value_is_never_spoken_*`). |
| No secure-desktop / UAC bypass | The Windows client runs at the user's normal integrity level; no UIAccess, no driver, no UIPI bypass. The lock screen, UAC prompts and other secure-desktop surfaces are intentionally not read. |
| No keystroke filtering on Android | The service config does **not** request `canRequestFilterKeyEvents`; Tobi cannot intercept or block keys, so every other accessibility tool and every recovery shortcut keeps working. |
| TalkBack stays reachable | Tobi never changes `enabled_accessibility_services`; on/off happens only in Android's own settings. The Settings screen only *reads* the value (`isServiceListed`, exact component match) and offers a button that opens the system settings page. |
| Honour other screen readers | Windows warns when `SPI_GETSCREENREADER` is set; Android announces the overlap with TalkBack. Tobi never stops or reconfigures NVDA, JAWS or TalkBack. |
| No screenshots | Nothing in TA-002/TA-003 captures the screen; only the accessibility tree is read. |
| Clear controls | Mute and stop chords on Windows; stop-speech and mute gestures on Android; the service can be switched off from system settings at any time. |

## 4. Windows accessibility API evaluation (directive TA-002 "evaluate Authenticode/UIAccess")

| Option | Decision | Reason |
| --- | --- | --- |
| UI Automation (managed `System.Windows.Automation`) | **Chosen** | The supported Windows accessibility API. Legacy MSAA/IAccessible2 content is bridged by the OS into UIA, so legacy Win32 controls are read through the same code path. |
| Direct MSAA / IAccessible2 | Not used | Would duplicate what UIA already bridges; the cost of two adapters is not justified for a test candidate. |
| UIAccess | **Not requested** | UIAccess needs a signed executable installed under `Program Files` and lets a process read elevated windows. The directive forbids bypassing OS security controls; the practical gain (reading elevated dialogs) does not justify that footprint. Reading the *user's own* windows at medium integrity is sufficient for documents, browsers and office apps. |
| Authenticode signing | **Recommended, not yet done** | The build is unsigned (no certificate is held). Signing would remove SmartScreen warnings and is a prerequisite if UIAccess is ever reconsidered. Recorded as an open item in `KNOWN-LIMITATIONS.md`. |
| Secure desktop | Not accessed | Lock screen, UAC and Ctrl+Alt+Del screens are never read or automated. |
| `SPI_GETSCREENREADER` | Read only | Used to detect another running screen reader and warn. |

## 5. Known limitations (honest list)

- **No Braille output yet** — TA-004/TA-005 add translation and a display
  contract. Tobi Screen currently speaks only.
- **Windows: no notifications, no braille, no speech-friendly review cursor
  with character/word navigation by chord** — these are the next Windows
  increments (review cursor, notification bridge).
- **Windows keyboard echo uses a low-level keyboard hook** scoped to the
  Tobi process, installed only while Tobi Screen is active *and* echo is on.
  Some antivirus products flag `WH_KEYBOARD_LL`; the hook never writes
  anywhere.
- **Windows hotkeys use `RegisterHotKey`**: if another application already owns
  a chord the registration fails for that chord and the rest keep working
  (the Settings page shows the chord list; the status text lists failures).
- **Android: no Braille, no per-app language switching, no script
  injection into web content** — web pages are read through the accessibility
  tree (Chrome/Firefox expose it), which is good for headings/links but not
  equivalent to a browser-specific reader mode.
- **Android gesture set is fixed** for this candidate; user-customisable
  gestures are a later UX increment.
- **Speech comes from the system engine** (System.Speech / Android TTS). Voice
  quality and availability of offline voices depend on the device; the
  fallback evaluation is in `SPEECH-FALLBACK-EVALUATION.md`.
- **Not a replacement for JAWS or TalkBack.** No end-user acceptance testing
  has been done. Automated tests and CI prove the decision logic, not the
  lived experience.

## 6. Automated coverage

| Layer | Test set | Scope |
| --- | --- | --- |
| .NET core | `core/dotnet/TobiAssistant.Core.Tests/ScreenReaderCoreTests.cs` (22 tests) | password protection at all verbosities, verbosity states, punctuation incl. whitespace collapse, caret/selection description, transient echo, scheduler preemption/dedup/Low-drop/queue shedding, navigation wrap-around, element list, continuous reading order |
| Kotlin twin | `apps/android/app/src/test/.../ScreenReaderCoreTest.kt` (26 tests) | the same cases against the Kotlin twin + exact service-listed detection |
| Windows app | builds with 0 warnings; `TobiScreenService` compiled against the real UIA assemblies | adapter wiring (runtime behaviour needs a device, §7) |
| Android app | JVM unit tests + lint | adapter helpers (runtime behaviour needs a device, §7) |

The Windows/Android adapters are thin by design; their behaviour on a real
desktop/phone is what §7 verifies.

## 7. Manual acceptance procedure (NOT YET PERFORMED — required before any claim)

Equipment: a Windows 10/11 PC with a speaker or headset, and an Android 8+
phone (the pilot phone), each with Tobi Assistant installed from this build.

### Windows (TA-002)

| # | Step | Expected |
| --- | --- | --- |
| W1 | Settings → enable *Tobi Screen* → *Start* | Tobi announces "Tobi Screen is running…" and reads the focused control. If NVDA/JAWS is running, a warning is spoken first. |
| W2 | `Tab` through Settings | Every control is announced with role, name and state. |
| W3 | Focus the font-size slider, then the "Delete everything" button | "slider, font size", "button, delete everything". |
| W4 | Open Notepad and type `Hello world` with echo = Words | Each word is spoken as you type. Switch echo to Off: nothing is typed back. |
| W5 | Open a login page with a password field; focus it and type | Only "password edit" is spoken — never the typed characters, at any verbosity. |
| W6 | Press `Ctrl+Alt+R` in this document's window | Tobi reads the window content from the top; speech can be stopped with `Ctrl+Alt+M`. |
| W7 | Press `Ctrl+Alt+Right` / `Left` in a browser page | Focus moves to the next/previous heading and reads it. |
| W8 | Press `Ctrl+Alt+H` | Tobi speaks the list of headings. |
| W9 | Press `Ctrl+Alt+X` | Tobi Screen stops; speech ends with "Tobi Screen stopped." |
| W10 | Lock the PC (Win+L) while Tobi Screen is running | Nothing is read on the lock screen; after unlock it resumes normally. |
| W11 | Start with Tobi Screen enabled, close Settings without disabling | On the next launch Tobi Screen starts automatically (it was left enabled). |

### Android (TA-003)

| # | Step | Expected |
| --- | --- | --- |
| A1 | Settings → *Tobi Screen* → open accessibility settings → enable *Tobi Screen* → return to Tobi | Tobi announces that Tobi Screen is running. The Settings page now says "Tobi Screen is turned on." |
| A2 | With TalkBack enabled as well | The announcement mentions both are active and how to choose. TalkBack remains enabled. |
| A3 | Touch-explore any screen | The item under the finger is spoken with role and state. |
| A4 | Swipe right / left | Next / previous heading is focused and spoken. |
| A5 | Swipe up / down | Next / previous item. |
| A6 | Swipe right then left | Next link. |
| A7 | Swipe up then down | The current window is read continuously; swipe down then up stops it. |
| A8 | Swipe left then right | Speech is muted; the same gesture resumes it. |
| A9 | Focus a password field and type | Nothing of the password is spoken. |
| A10 | Enable echo = Words in Tobi Settings and type in a notes app | Each word is spoken; turn echo Off and confirm nothing is echoed. |
| A11 | Disable *Tobi Screen* in system settings | Speech from Tobi Screen ends; TalkBack (if on) continues normally. |

Record results in `ACCESSIBILITY-TESTING-REPORT.md` §1D with device model,
OS build, build commit and the tester's name. Until these rows are filled in,
the capability matrix marks TA-002/TA-003 as "test candidate — device
acceptance pending".

## 8. Interoperability notes

- Tobi Screen never modifies another screen reader's configuration, never
  unregisters its hotkeys and never disables it.
- Tobi's own document reader (both platforms) and Tobi Screen share the speech
  engine: starting a document read stops screen-reader announcements and vice
  versa (`SpeakAnnouncement(interrupt)`), so the two never talk over each
  other.
- On Windows, `Ctrl+Alt+<letter>` chords were chosen to avoid NVDA's `Insert`
  and JAWS' `Insert`/`CapsLock` modifiers. Conflicts are reported in Settings.
- On Android, Tobi's gestures follow the TalkBack conventions (swipe
  right/left = next/previous by default in TalkBack; Tobi uses them for
  headings) — a known divergence to revisit with the pilot user.

## 9. 0.2.1 hardening — fail-closed protected fields (TA-MASTER-004 P0-4)

The independent review found that the Windows adapter trusted a cached flag
(`_focusedIsPassword`) that was written only when a focus event could be mapped
in full. If the next focus event failed (element vanished, access denied, a
slow provider), keyboard echo went on using the previous control's status — so
a password box reached without a usable focus event could, in principle, have
been echoed character by character. Corrected as follows (shared core +
adapter; covered by 12 .NET and 8 Kotlin tests):

| Situation | Before 0.2.1 | Since 0.2.1 |
| --- | --- | --- |
| A control's password status cannot be read | the whole mapping failed; the previous control's status stayed in force | `ProtectedFieldPolicy.Decide(statusKnown: false, …)` = **Unknown**, treated exactly like a known password field: nothing is fetched (not even the label), the node is announced "protected element", never read, never echoed |
| Focus event fails after a normal edit field | echo continued for the previous (unprotected) status | `FocusGuard.Observe(null, Unknown)` — echo and text reading stay off until a later observation proves the focused control unprotected |
| Focus moves without a (processed) focus event | echo trusted the last known status | **every keystroke re-establishes the control that has focus at that moment** (`AutomationElement.FocusedElement`) and echoes only when that probe and the focus guard agree on the very same unprotected control; the half-typed word is discarded otherwise |
| Caret/selection events of a subscribed edit control | read as long as the subscription existed | the control's status is re-read on every event and it must still be the focused, unprotected control — a control that turns into a password field (a "hide password" toggle) is no longer read |
| A control becomes a password field between the status read and the value read | value already fetched | the status is read again *after* the value; if it changed, the value is discarded |
| Echo formatter | refused only `EditableText && IsPassword` nodes | refuses any `IsPassword` node, whatever its role |
| Slow accessibility provider during echo | the probe ran inside the low-level keyboard hook (Windows removes hooks that answer late) | keystrokes are queued and echoed from a dedicated thread; keys that waited more than 1 s are dropped, never replayed |

Not changed: no keystroke log, no history, no persistence — the only state is
the half-typed word, which is cleared on every focus change and now also on
every refused keystroke.

### Additional Windows acceptance rows (NOT YET PERFORMED)

| # | Step | Expected |
| --- | --- | --- |
| W12 | Type in a normal edit field (echo on), then click a password field and type immediately | The first keystrokes in the password field are never echoed, even if the screen reader has not announced the password field yet |
| W13 | Type in a normal field, press Alt+Tab to a window that does not respond to accessibility requests, keep typing | No echo while the focused control cannot be established; echo returns when a readable control is focused |
| W14 | On a login form with a "show password" toggle: focus the password field, toggle show, type, toggle hide, type | Nothing typed after "hide" is echoed or read as caret text |
| W15 | Type quickly (10 keys/s) in Notepad for a minute with echo on | Echo keeps up; the hook is never removed by Windows (echo does not stop permanently) |

## 10. 0.3.0 work — strengthening the screen reader (TA-MASTER-004 P1)

Shared core (C# + Kotlin twins, unit-tested): `ReviewCursor` (character / word /
line / paragraph units, positions, numbering, edge reporting), `TableNavigator`
(rows, columns, cells, merged-cell spans, edge reporting), `BindingMap` (gesture →
action with reserved emergency controls and a swap rule), `NotificationPolicy` +
`NotificationDeduper` (own / secret / chatter / empty / duplicate verdicts, 200-character
cap, 10 s duplicate window) and `WindowList` (ordered open-windows list with a cursor).

| P1 requirement | Windows adapter | Android adapter | Status |
| --- | --- | --- | --- |
| Review cursor: character, word, line, paragraph | `Ctrl+Alt+Shift+L` reads the line at the caret; `Ctrl+Alt+Shift+Right/Left` review by word (or character / paragraph after `Ctrl+Alt+Shift+G`); `Ctrl+Alt+Shift+Down/Up` review by line. Text comes from the focused control's `TextPattern` document with the caret offset; protected or unreadable controls are never reviewed. | *Next review unit* action cycles item → word → character; swipe up / down then step through the focused item's text. | Implemented, **not run on hardware** (rows R1–R6) |
| Editable text, cursor and selection navigation | Existing caret/selection announcements (now re-validated per event, §9) plus the review cursor above. | Existing caret/selection announcements plus the review cursor. | Implemented, not run on hardware |
| Table / spreadsheet navigation | Inside a `GridPattern` (Excel, data grids, Word tables) the review arrows move between cells and rows and announce "row 2 of 5, column 1 of 3: …"; `Ctrl+Alt+Y` / `Ctrl+Alt+Shift+Y` move to the next / previous table. | Table-row / table-column actions on `collectionItemInfo` grids. | Implemented, not run on hardware (rows R7–R8) |
| Notification announcements | Setting *Announce notifications* (off by default). Watches the taskbar's "New notification" button (UIA `AutomationId` `NewNotification`); if the button is not found on a Windows version, Settings says so. Policy applied. | Setting *Announce notifications* (off by default); `TYPE_NOTIFICATION_STATE_CHANGED` through the shared policy (`VISIBILITY_SECRET` content and service/progress/status categories are not read). | Implemented, **not verified on any Windows version / device** (rows R9–R10) |
| Accurate active-window / application announcements | In addition to `WindowOpened`, a `EVENT_SYSTEM_FOREGROUND` WinEvent hook announces the window you switch to (Alt+Tab, taskbar clicks) with its title **and application name**, de-duplicated. | Window events already announce the application label; unchanged. | Implemented, not run on hardware (row R11) |
| Open applications / windows list | `Ctrl+Alt+W` lists visible top-level windows (tool windows and cloaked windows excluded) starting at the current one; `Ctrl+Alt+Shift+W` moves; `Ctrl+Alt+Shift+A` switches to the announced window. `Ctrl+Alt+L` lists the controls. | *Open windows list* action reads the interactive-window list. | Implemented, not run on hardware (rows R12–R13) |
| Background operation after the main window closes | Setting *Keep Tobi Screen running after the main window is closed*: closing the window hides it, Tobi stays in the notification area. | An enabled Android accessibility service is kept running by Android itself; no change needed. | Implemented, not run on hardware (row R14) |
| User-selectable startup behaviour | *Start Tobi Screen*: *When Tobi starts* (default), *Never*, *When I sign in to Windows* (per-user `HKCU\…\Run` entry with `--background`; no administrator rights; removed again when another option is chosen). | Android restarts an enabled service after boot by itself; on/off stays in Android settings. | Implemented, not run on hardware (row R15) |
| Customizable Android gestures | Shortcuts were already customizable; the same idea. | Six gestures can be re-bound in Settings → Tobi Screen → Gestures (23 actions, swap rule); *swipe down then up*, *swipe left then right* and *double-tap* are reserved and never loaded from user data. | Implemented, not run on hardware (rows R16–R17) |
| Independent emergency recovery and mute controls | Mute (`Ctrl+Alt+M`), stop (`Ctrl+Alt+X`) and toggle (`Ctrl+Alt+T`) shortcuts (conflicts are spoken) **plus the notification-area menu** *Stop Tobi Screen* / *Exit*, which needs neither speech nor shortcuts. | *Swipe left then right* mutes; *swipe down then up* stops speech at once and says "Swipe down then up again to stop Tobi Screen"; a second swipe within 5 s stops Tobi Screen with `disableSelf()` — only this service; TalkBack and every other accessibility service are untouched. | Implemented, not run on hardware (rows R18–R19) |
| Better browser / Office / file-manager navigation | Headings, links, form controls, tables and lists are navigated through what each application exposes to UI Automation (Edge, Firefox and Chrome expose headings and links; Word exposes headings; Excel exposes a grid). Landmarks: **not available** — the managed .NET UI Automation wrapper has no landmark property, so no landmark shortcut is registered on Windows. | Headings, links, items, tables through the accessibility tree. Landmarks: not mapped. | Partly implemented; landmarks and application-specific testing open (row R20) |
| Voice feedback for system commands | Every shortcut speaks its result or an explicit edge ("Last window", "End of row", "Nothing to review here"). | Every action speaks its result. | Implemented, not run on hardware |

### Additional acceptance rows (NOT YET PERFORMED)

| # | Step | Expected |
| --- | --- | --- |
| R1 | Windows, Notepad: type three lines, press `Ctrl+Alt+Shift+L` | The line with the caret is read: "line 1 of 3: …" |
| R2 | Press `Ctrl+Alt+Shift+Right` four times, then `Ctrl+Alt+Shift+Left` once | "word 1 of N: …", "word 2 of N: …" …; the caret does not move; then the previous word again |
| R3 | `Ctrl+Alt+Shift+G` twice, then `Ctrl+Alt+Shift+Right` | "Reviewing by characters", "Reviewing by paragraphs"; then a character ("capital T"), then a paragraph |
| R4 | Focus a password field and press `Ctrl+Alt+Shift+L` / `Ctrl+Alt+Shift+Right` | "Nothing to review here." — nothing of the password is spoken |
| R5 | Android: assign *Next review unit* to *swipe up then down*; focus a paragraph; swipe up then down, then swipe up | "Reviewing words", then "word 1 of N: …"; the next swipe reads word 2 |
| R6 | Android: swipe up then down again, then swipe up | "Reviewing characters", then a single character |
| R7 | Windows, Excel: focus a cell, press `Ctrl+Alt+Shift+Right`, then `Ctrl+Alt+Shift+Down` | "row 1 of N, column 2 of M: <cell>", then "row 2 of N, column 2 of M: <cell>" |
| R8 | Android, a table or spreadsheet: assign *Next table row* to a gesture and use it | "row 2 of N, column 1 of M: …" |
| R9 | Windows: enable *Announce notifications*; have another app show a notification | The notification text is spoken once; the same notification again within 10 s is not repeated |
| R10 | Android: enable *Announce notifications*; receive a message notification, then a "secret" (lock-screen-hidden) one | The message is spoken; the secret one is not |
| R11 | Windows: Alt+Tab between two open windows several times | Each switch announces the window title and application; repeated switches to the same window are not re-announced |
| R12 | Windows: open three windows; `Ctrl+Alt+W`, `Ctrl+Alt+Shift+W`, `Ctrl+Alt+Shift+A` | "3 windows open: …", "Window 1 of 3: …" (the current one), the next window, then that window comes to the front |
| R13 | Windows: `Ctrl+Alt+L` in a dialog | "form control list: …" with the dialog's controls |
| R14 | Windows: enable *Keep Tobi Screen running…*, close the window | Tobi Screen keeps running; a Tobi icon appears next to the clock; its right-click menu offers Open / Stop Tobi Screen / Exit |
| R15 | Windows: choose *When I sign in to Windows*, sign out and in | Tobi Screen is running without a window; choosing *When Tobi starts* removes the sign-in entry |
| R16 | Android: Settings → Tobi Screen → Gestures: set *swipe right* to *Read the whole screen* | Swipe right then reads the screen; *swipe up then down* received the previous action of swipe right (next heading) |
| R17 | Android: try to change *swipe left then right* | It is not listed; it keeps muting |
| R18 | Android: swipe down then up once, wait 6 s, swipe down then up again | Speech stops and "Swipe down then up again to stop Tobi Screen." is spoken both times; Tobi Screen is still on |
| R19 | Android: swipe down then up twice within 5 s | "Tobi Screen is stopping."; Tobi Screen is off in Android settings; TalkBack (if on) is unaffected |
| R20 | Windows: Edge / Firefox / Word / File Explorer: `Ctrl+Alt+Right`, `Ctrl+Alt+Down`, `Ctrl+Alt+N` | Headings, links and form controls are found in the order shown on screen |

## 11. 0.3.0 — Windows interface corrections (interactive acceptance, NOT PERFORMED)

The automated render harness (`tools/ui-screenshots`, run on a Windows 11
runner in CI) proves layout, sizes, visibility, accessible names and state
logic offscreen. The rows below need a Windows PC with a keyboard, a screen
reader and speakers; none has been run.

| Row | Steps | Expected |
| --- | --- | --- |
| W21 | Narrator or NVDA on the Documents page: press **Reading dates…**, then Tab through the six date fields | Each field is announced with its name ("Imported on or after", "Imported on or before", …), its value or "Select a date", and the help text with the short date format; the calendar button is announced "Show calendar, button" |
| W22 | Type a date in a field (for example `31/12/2027` or `12/31/2027` depending on your region) and press Tab | The date is announced once, on one line; the field never grows to two lines; the document list updates |
| W23 | Set "Read on from" to 10 January 2027 and its "to" date to 2 January 2027 (reversed range) | The message "Read on dates: The “to” date (…) is before the “from” date (…)." is announced; both fields are reported "Invalid date range"; the list is unchanged |
| W24 | Press **Ctrl+B** three times; listen; then press **Ctrl+Shift+B** | "Navigation compact." → "Navigation hidden. Press Control B to show it again." → "Navigation expanded."; then "Navigation expanded." again; the page widens each time |
| W25 | With the navigation hidden, press Shift+Tab repeatedly from the search field | Focus never lands on an invisible navigation button; it goes to the Navigation button in the status bar |
| W26 | Start reading a document, press **Ctrl+Shift+P**, **Ctrl+Shift+O** and **More → Distraction-free reading** | Speech continues without a pause; the highlighted sentence stays; only play/pause, Stop and the exit controls remain visible; **Esc** restores the toolbar |
| W27 | While reading page 1, say or press "go to page 2"; switch to **Original view** | The original of page 2 is shown and the label reads "Original view: Page 2 of 2"; the page fills the view width (no horizontal scrollbar) |
| W28 | In Original view press **Previous page** while reading continues on page 2 | The view shows page 1; the status says "Viewing page 1 of 2 — reading is on page 2"; a "Return to reading page" button appears; pressing it shows page 2 again |
| W29 | Windows display scaling at 100 %, 150 % and 200 %: open Documents, Reader and Settings | Text and controls stay sharp and fully visible; at 200 % on a 1080p monitor the whole window (status bar included) fits on screen |
| W30 | Settings → Appearance → Font scale at 200 %, with Narrator | Every control in Documents, Reader and Settings still fits (no clipped labels); the Documents page scrolls as a whole if the window is too short |
