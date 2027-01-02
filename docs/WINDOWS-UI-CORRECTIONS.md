# Windows interface corrections — what changed, how it was verified, what remains open

**Date:** 2 January 2027 · **Release:** v0.3.0 (pre-release, test candidate) ·
**Commits:** `52c1957` … `75c1318` on `main`

This note answers the five Windows interface defects reported with screenshots
and corrected for v0.3.0. Each section says what was wrong, what the
application does now, and which automated check covers it. The verification
limits are stated once, at the end: **every render here was made offscreen by
the real WPF layout engine on a Windows 11 machine; nothing was clicked with a
mouse or a keyboard, and no screen reader was running.**

The complete list of checks with their measured values is
[`WINDOWS-UI-RENDERS-REPORT.md`](WINDOWS-UI-RENDERS-REPORT.md) (238 checks,
0 failed, for commit `75c1318`). All 30 renders are attached to the v0.3.0
pre-release as `Tobi-Assistant-windows-ui-screenshots.zip`; twelve are
reproduced below from `docs/images/windows-ui/`.

## 1. Date pickers and the reading-date filters

**Was wrong:** the date fields shared the filter row with a fixed top margin,
their text and the "Select a date" placeholder wrapped onto two lines, the
calendar icon was not aligned with the field, and the fields had no common
size.

**Now** (`Views/DocumentsView.xaml`, `App.xaml`, `Services/NoWrapText.cs`,
`Services/DateWatermarkConverter.cs`):

- A dedicated `DatePicker` / `DatePickerTextBox` style. The text host is the
  `PART_ContentHost` scroller a WPF text box draws through; the placeholder
  and the date never wrap (a long date scrolls inside its field), and the
  placeholder is trimmed with an ellipsis if a field is ever too narrow.
- Every field is 210 × 40 px at 100 % font scale (one width, so all six line
  up), with a 40 px calendar button that fills the field height and sits
  flush at its right edge. The width follows the font scale by half of the
  font growth (260 px at 150 %, 310 px at 200 %): two full-size fields would
  push a date-range group past the edge of a 1280 px window.
- The three ranges — *Imported*, *Last opened*, *Read on* — live in their
  **own layout row** under the type/status/sort filters, toggled by
  **Reading dates… / Hide reading dates**. Each complete group (label, both
  fields) is one unit of a wrapping panel: a group moves to the next line as
  a whole, never a label without its fields.
- **Validation:** a range whose "to" date is before its "from" date is never
  applied silently. Both fields get a red border with the item status
  "Invalid date range", the error line announces "Read on dates: The “to”
  date (2 Jan 2027) is before the “from” date (10 Jan 2027)." (live setting
  assertive), and the list keeps its previous content until the range is
  corrected or **Clear filters** is used.
- **Inclusive ends:** the query covers the start of the "from" day to the
  last millisecond of the "to" day in the computer's time zone (shared core
  `DateRange.ToUnixRange`, unit-tested to the millisecond; the Kotlin twin
  has the same tests).
- Each field has an accessible name ("Imported on or after", …), help text
  that ends with the short date format of the current region, and the
  placeholder text "Select a date".

**Defects the renders found during this work (all fixed):** the six pickers
had lost their change handler in the rewrite (filters never applied); the
placeholder was invisible (WPF raises its visual state before the field has a
template); a chosen date was stored but **never drawn** (the template's text
host had the wrong part name); a long date widened the field to 310 px and
pushed the second field off-screen; combo boxes were white-on-grey in the
high-contrast theme.

**Checks:** `documents-dates-{940x600,1280x860,1920x1080}-light` (own row, no
overlap with the filter row or the list, field size, single-line text and
placeholder, calendar button geometry, nothing clipped on the right),
`…-typed` (a chosen date is drawn on one line and does not widen the field),
`…-reversed-range` (message shown, both fields marked), `…-dark`,
`…-highcontrast`, `…-fontscale1.5`, `…-fontscale2.0`, `…-density200`; unit
tests `DateRangeTests` (.NET 3 + Kotlin 3).

![Documents with the reading dates at 1920 × 1080](images/windows-ui/documents-dates-1920x1080-light.png)

![A reversed range is reported and both fields are marked](images/windows-ui/documents-dates-1280x860-reversed-range.png)

## 2. Collapsible navigation

**Now** (`MainWindow.xaml`, `MainWindow.xaml.cs`, shared `SidebarStates`):

- Three states: **expanded** (240 px, full labels), **compact** (96 px rail
  with short labels — Home, Docs, Read, Help, Braille, Settings) and
  **hidden**. The content area takes the released width at once. Both widths
  follow the font scale so the full labels are not clipped at 200 %.
- **Navigation** button at the left of the status bar (outside the
  navigation, so it stays reachable when the navigation is hidden) or
  **Ctrl+B** cycles the three states; **Ctrl+Shift+B** expands from any
  state. The chosen state is saved and restored at the next start.
- Each change is announced ("Navigation expanded." / "Navigation compact." /
  "Navigation hidden. Press Control B to show it again."), and the button's
  item status names the current state.
- Every navigation button keeps its **full accessible name** in every state;
  only the visible label shortens. In the hidden state the buttons are not
  visible and cannot hold focus; if focus was inside the navigation when it
  was hidden, it moves to the page content.
- On a short window the navigation list scrolls; the footer is docked first
  so it can never be squeezed out.

**Checks:** `mainwindow-{expanded,compact,hidden}-{940x600,1280x860}` (column
width, content starts at width + 16, six buttons with full names, compact
buttons inside the rail, hidden = none shown and none focused, toggle
reachable with its item status, state remembered); unit tests
`SidebarStateTests` (.NET 1 + Kotlin 1).

![Compact navigation](images/windows-ui/mainwindow-compact-1280x860.png)

![Hidden navigation](images/windows-ui/mainwindow-hidden-1280x860.png)

## 3. Collapsible reader controls and distraction-free reading

**Now** (`Views/ReaderView.xaml`, `ReaderView.xaml.cs`):

- The **playback panel** (follow reading, return to position, sentence /
  paragraph / page buttons, speed) collapses on its own with the **Hide
  playback controls / Show playback controls** button or **Ctrl+Shift+P**. A
  compact row always remains: position text, **Play/Pause**, **Stop**, the
  expand button.
- The **Original view page and zoom controls** collapse with **Hide page
  controls / Show page controls** or **Ctrl+Shift+O**; the page indicator
  stays. The bottom bar wraps its buttons as whole groups with the indicator
  first, so the indicator is never cut off.
- **Distraction-free reading**: **More → Distraction-free reading** or
  **Ctrl+Shift+D** hides the toolbar, search and view controls and leaves the
  text with play/pause, stop and **Exit distraction-free**; **Esc** leaves.
- Collapsing a panel or entering distraction-free mode does not touch the
  reading position, the highlighted sentence or speech playback: the checks
  compare the page, the highlighted sentence and the speaker state before and
  after. The two panel states are remembered.
- The More menu follows the font scale.

**Checks:** `reader-original-panels-collapsed`, `reader-reading-distraction-free`
and the corresponding state checks (play/pause, stop and the expand button
remain visible; position, highlight and speaker state unchanged; toolbar
restored on exit).

![Distraction-free reading](images/windows-ui/reader-reading-distraction-free-1280x860.png)

## 4. Reading position and the Original view

**Was wrong:** with reading on page 2, the Original view could still show
page 1 — the view only changed when the user browsed, and nothing said
whether the page on screen was the page being read.

**Now** (shared `PageFollowPolicy`, unit-tested in C# and Kotlin):

- With **Follow reading** on, the Original view always shows the page being
  read. The policy is driven by the sentence-start callback and by page
  commands, so when reading moves to page 2 the original of page 2 appears
  and the indicator reads "Original view: Page 2 of 2".
- **Manual browsing is the user's**: Previous / Next page shows the chosen
  page, the indicator reads "Viewing page 1 of 2 — reading is on page 2", the
  status line says so, and a **Return to reading page** button appears. When
  the reading comes back to the page on screen, following resumes by itself;
  switching Follow reading off and on also returns to the reading page.
- Until the user zooms, each page opens **fitted to the width of the view**
  instead of at its raw size behind a horizontal scrollbar; **Fit page**
  returns to that. The page has a white background and a thin border so its
  edges are visible.

**Checks:** `reader-original-following` (reading moved to page 2 by the voice
command "go to page two"; the view follows; indicator; page shown ≤ the view
width), `reader-original-detached` (manual browsing detaches; indicator;
return button only when detached; reading returning re-attaches; follow off
and on), unit tests `PageFollowPolicyTests` (.NET 7 + Kotlin 7).

![Original view following the reading on page 2](images/windows-ui/reader-original-following-1280x860.png)

![Manual browsing on page 1 while reading is on page 2](images/windows-ui/reader-original-detached-1280x860.png)

## 5. Responsive layout, display scaling and font size

**Now:**

- **Window minimum 940 × 480** (was 940 × 600). At 200 % display scaling a
  1080p monitor offers about 960 × 540, so the previous minimum put the
  status bar with the talk button off-screen.
- **Documents page:** the list takes the height the header rows leave and
  never less than one full row (72 px); when the window is too short for the
  header rows, the list and the action buttons, the **whole page scrolls**
  and whatever receives keyboard focus is brought into view. A large library
  scrolls inside the list, not the page (checked with 31 documents). At the
  minimum size with the navigation expanded and the dates shown the list
  shows one row at a time; **Hide reading dates** gives it at least 120 px.
- **Font scale** (Settings → Appearance) now reaches every interface text —
  tool buttons, primary buttons, headings, the reader toolbar, Home, Help,
  Settings and Documents — and the date fields and the navigation width.
  Before this work the setting was saved but never applied; during it, the
  first renders showed toolbar buttons fixed at 15 pt.
- Renders were made at 940 × 600, 940 × 480, 1280 × 860 and 1920 × 1080, at
  150 % and 200 % font scale, at 200 % pixel density (the same layout a
  192-DPI display shows) and in the dark and high-contrast themes.

**Checks:** list height thresholds per size, page scroll at 940 × 480 with
the action buttons reachable by scrolling, navigation scrolling with its
footer kept, reading area ≥ 200 px at 940 × 600 and at 940 × 480 with the
playback panel collapsed, toolbar text / navigation width / labels / fields
at 150 % and 200 %, nothing clipped on the right.

![Minimum width with the dates shown](images/windows-ui/documents-dates-940x600-light.png)

![Minimum height, scrolled to the action buttons](images/windows-ui/documents-dates-940x480-scrolled.png)

![200 % font scale](images/windows-ui/documents-dates-1920x1080-fontscale2.0.png)

![A 31-document library scrolls inside the list](images/windows-ui/documents-library30-1280x860.png)

## How the renders are made

`tools/ui-screenshots` is a console program that builds the real application
object (`App`), its services and `MainWindow`, imports the two-page fixture
`tests/fixtures/native_text.pdf`, installs a fresh settings store, lays the
window content out at the requested size and renders it with
`RenderTargetBitmap`. It runs in CI on `windows-latest` (Windows 11, build
26100) in the job *Windows UI regression renders*; a failed check fails the
job. Locally on a Windows PC with the .NET 8 SDK:

```
dotnet run --project tools/ui-screenshots -c Release -- artifacts\screenshots
```

The report (`REPORT.md`, `report.json`) and a zip of the renders are
produced next to the images.

## What this does not prove

- **No interactive session.** No window was shown, nothing was clicked or
  typed on a keyboard, Narrator / NVDA / JAWS were not running. How the
  controls are announced and how focus moves in practice is covered only by
  the acceptance rows W21–W30 in
  [`SCREEN-READER-EVALUATION.md`](SCREEN-READER-EVALUATION.md) §11, which
  are **open**.
- **No audible speech.** The speaker was never started in the harness; the
  "speech unchanged" checks compare the speaker's state flags.
- **Display scaling as layout only.** A real monitor's DPI negotiation,
  per-monitor changes when a window is dragged between screens and the
  Windows text-size setting were not observed.
- **Software rendering.** A GPU driver may rasterise differently (sub-pixel
  text, scrollbar sizes).
- **WPF behaviour noted while testing:** a date value set on a picker that
  has never been laid out is not displayed when its template is applied. The
  application never sets date values programmatically (it only clears them),
  so users do not meet this; the harness lays the panel out before choosing
  dates, as a user does.
