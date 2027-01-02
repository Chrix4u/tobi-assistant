# Tobi Assistant 0.1.0 — Installation and user guide

## Android

### Install

1. Copy `Tobi-Assistant-0.1.0.apk` to the phone (download, USB, or a file
   share).
2. Open it from the Files app. Android will ask to allow installing from that
   source — confirm. The app needs only one permission: **Camera**, which it
   requests the first time you use *Scan and Read*.
3. The app icon is a blue rounded square with an open white book and a yellow
   speech dot.

Requirements: Android 7.0 (2016) or newer. No internet needed — the app has
**no internet permission**, so documents can never leave the phone.

### Everyday use (TalkBack steps)

- **Read a printed document:** open Tobi Assistant → *Scan and Read*. Hold the
  phone over the page, tap **Take photo** (or double-tap with TalkBack). Each
  capture is spoken: "Photo captured. Page 1 in the session." Capture more
  pages or tap **Done, recognize pages**. Progress is spoken per page
  ("Recognizing page 2 of 3"), then the document opens in the reader.
- **Read a file (photo or PDF):** *Open Document* → pick one or more files.
  Text-based PDFs are read directly; scanned PDFs are recognized on the phone.
- **Listen:** tap the big **Read aloud** button. While reading the current
  sentence is highlighted. Tap **Pause** to stop, **Read aloud** again to
  continue from the same sentence.
- **Navigate:** `‹` / `›` move one sentence, `‹¶` / `¶›` one paragraph,
  `«` / `»` one page. Everything is announced with page and position.
- **Speed:** the slider at the bottom changes reading speed live
  (0.5×–3×).
- **Search:** the search icon → type a word or phrase → results are listed
  with page numbers; tapping one jumps straight there.
- **Bookmarks:** the **+** icon bookmarks the current sentence; the
  **list** icon shows and deletes bookmarks.
- **Exports / sharing:** the **share/export** icon → *Export as text*,
  *Export searchable PDF*, or *Share document* (shares a searchable PDF via
  WhatsApp, email, etc.). Exported searchable PDFs keep the original page
  image and add invisible selectable text — colleagues without any special
  software can open, search and copy from them.
- **Resume:** Tobi remembers where you stopped, per document, forever until
  you delete it. Find everything under *My Documents*.
- **Settings:** theme (system/light/dark), text size, reading speed, voice
  pitch, installed voice, spoken status messages, a shortcut to the system
  text-to-speech settings, and **Delete all documents and data** (permanent).

## Windows

### Install (recommended)

1. Run `Tobi-Assistant-0.1.0-Setup.exe`. The installer wizard is fully
   keyboard-driven and reads correctly with Narrator (Win+Ctrl+Enter),
   NVDA and JAWS. Accept the licence, choose *Install*, then *Finish* to
   launch.
2. No admin rights are required. Everything installs under
   `C:\Program Files\Tobi Assistant`; your documents live in
   `%AppData%\LightworldTech\TobiAssistant`.

**No-install alternative:** unzip `Tobi-Assistant-0.1.0-Portable-win-x64.zip`
anywhere and double-click `TobiAssistant.exe` (the build is self-contained —
no .NET installation needed).

### Everyday use (keyboard + screen reader)

- Launch from the Start menu ("Tobi Assistant") or the desktop icon.
- **Open Document** (Alt+O) → choose images or a PDF → progress is spoken and
  shown in the status bar → the reader opens automatically.
- **Read aloud** (Alt+R) starts; the same button becomes **Pause**;
  **Resume** continues mid-sentence. **Stop** (Alt+S) keeps your position.
- Arrows aren't needed: **‹ ›** move a sentence, **‹¶ ¶›** a paragraph,
  **« »** a page; all with clear labels. **Ctrl+F** jumps to search.
- **Bookmark** (Alt+B) marks the current sentence; **Bookmark list** shows
  them; Enter on one jumps to it.
- **Export text / Export searchable PDF / Share** produce the same accessible
  exports as on Android; *Share* reveals the file in Explorer.
- **Settings** (from Home): theme, text size, reading speed, voice (all
  installed Windows voices), spoken status messages, and
  **Delete all documents and data**.
- Status messages are announced by your screen reader automatically (the
  status bar is a UIA live region), and optionally by Tobi's own voice.

## Word, Excel, PowerPoint, HTML and EPUB documents (test candidate, after 0.1.3)

Tobi now reads more than PDFs and photos. Open a **.docx**, **.xlsx**, **.pptx**,
**.html**, **.epub** or **.txt** file the same way: Windows — Open document;
Android — the file picker or share/Open with Tobi. Tobi reads the text in
order and tells you what is a heading, a list item or a table row. Excel
sheets become one page per sheet; PowerPoint slides one page per slide; EPUB
chapters one page per chapter. The original file is kept.

Older Office files (.doc, .xls, .ppt), comments, footnotes and protected
e-books are not read yet — Tobi says so instead of showing an empty document.

## Magnifier (Android, test candidate, after 0.1.3)

On the Home screen, **Magnifier** turns the phone into a magnifier: a slider
zooms from 1 to 5 times, **Invert colours** and **Grayscale** improve
contrast, **Torch** lights the LED, and you can switch to the front camera.
Nothing is saved and nothing leaves the phone.

## Tobi Voice — speak a command (test candidate, after 0.1.3)

Tobi can take a short spoken command. It listens **only while you hold the
talk button** — there is no wake word, nothing is recorded, and nothing needs
the internet.

**Windows:** in a document, hold the **Hold to talk (F9)** button in the status
bar (or hold the F9 key), say the command, release. **Android:** hold the
**Hold to talk** button in the reader's top bar, say the command, release.

You can say: read, pause, resume, stop, next sentence, previous sentence, next
paragraph, previous paragraph, next page, previous page, page three, read page
five, search for contract terms, faster, slower, repeat, documents, settings,
help, braille, what can I say.

**Deleting by voice needs two steps** (since 0.2.1). "Delete this document"
makes Tobi ask you to confirm. Say **yes** to go ahead or **no** to cancel.
Anything else does nothing, and the question closes after 30 seconds. The
question is only about the document that was open when you asked: if you open
another document first, the question is withdrawn and nothing is deleted.
**Deleting everything by voice is not available** — use Settings, Privacy,
"Delete all data" instead.
Instructions written inside a document are never treated as commands, and Tobi
pauses its own voice before it listens. The microphone is open only while you
hold the talk button: release it and Tobi stops listening at once. If you hold
it for 30 seconds without releasing, Tobi closes the microphone by itself.
On Android, Tobi Voice needs Android 12 or later with the phone's offline
speech model installed; on other phones Tobi says so and does not listen.

## Braille — write, translate and learn (test candidate, after 0.1.3)

Tobi now writes Braille. It is a **test candidate**: the translation is checked
against the reference Braille translator, but no Braille reader has used it yet
and no physical Braille display is supported.

**What Tobi writes:** uncontracted English Braille (UEB Grade 1) and 8-dot
computer Braille. Contracted Grade 2 is available in Convert when the bundled Liblouis engine loads. Characters with no Braille
cell (for example ɛ and ɔ) are left out and listed on screen — never invented.

**Windows.** Braille → Write. Hold the dot keys together and release to finish
a cell: **F D S** are dots 1 2 3, **J K L** are dots 4 5 6, **A** is dot 7,
**;** is dot 8. Space writes a blank cell; Backspace deletes the last cell. The
big Braille line shows what you typed; below it is the print reading, which is
also spoken. Export as BRF (for embossers and Braille note-takers) or PEF.
"Convert all my documents" writes one BRF and one PEF file per document into a
folder you choose. The practice display shows what a 20-cell refreshable
display would show.

**Android.** Braille → Write. Tap the dots (one or several fingers), then
"Finish cell". Share as BRF or PEF from the buttons below.

**Convert text or Braille (both platforms).** Open Braille → Convert.
Choose Print text to Braille (or Unicode Braille to print), select English
Grade 1 or Computer Braille, paste/type your input and select Convert now.
For example, `hello` becomes `⠓⠑⠇⠇⠕`; choosing Braille to text and pasting
those cells produces a print preview. Original paragraph breaks are retained.
Results can be copied, print previews spoken, and complete forward
translations exported as BRF (six-dot cells only) or PEF (including eight-dot).
Unsupported characters are identified; incomplete forward translations
cannot be copied as complete results or exported. Verify back-translation against the original. The built-in Grade 1 and eight-dot modes remain available; select Liblouis Grade 2 for contracted conversion or Liblouis Grade 1 / linear maths for UEB expressions such as 2 + 3 = 5. This runs locally.

**Learn Braille** (both platforms): five lessons — the alphabet, numbers,
punctuation, the three signs (capital, number, letter) and words. Tobi asks for
a letter or sign; you dot it. A wrong chord repeats the hint.

## Tobi Screen — the screen reader (test candidate, after 0.1.3)

Tobi Screen reads other applications aloud, not just Tobi's own documents.
It is **off by default** and is a **test candidate**: its behaviour has been
unit-tested but not yet tried on a real Windows PC or Android phone, so it is
not a replacement for JAWS or TalkBack. Please report what works and what
does not.

**Windows.** Settings → *Tobi Screen* → tick *Enable Tobi Screen* → *Start
Tobi Screen now*. Tobi reads the control you move to with `Tab` or the mouse.

| Keys | Action |
| --- | --- |
| `Ctrl+Alt+M` | Mute or resume speech |
| `Ctrl+Alt+X` | Stop Tobi Screen |
| `Ctrl+Alt+T` | Start or stop Tobi Screen |
| `Ctrl+Alt+Right` / `Left` | Next / previous heading |
| `Ctrl+Alt+Down` / `Up` | Next / previous link |
| `Ctrl+Alt+N` / `B` | Next / previous form control |
| `Ctrl+Alt+H` | List the headings on the screen |
| `Ctrl+Alt+R` | Read the whole window from the top |
| `Ctrl+Alt+P` | Change how much punctuation is spoken |
| `Ctrl+Alt+V` | Change how much detail is spoken |
| `Ctrl+Alt+Shift+L` | Read the line at the caret (review; the caret itself does not move) |
| `Ctrl+Alt+Shift+Right` / `Left` | Review the next / previous word; in a table: next / previous cell |
| `Ctrl+Alt+Shift+Down` / `Up` | Review the next / previous line; in a table: next / previous row |
| `Ctrl+Alt+Shift+G` | Change what is reviewed: word, character, paragraph |
| `Ctrl+Alt+Y` / `Ctrl+Alt+Shift+Y` | Next / previous table |
| `Ctrl+Alt+L` | List the controls on the screen |
| `Ctrl+Alt+W` | List the open windows (the one you are in is announced first) |
| `Ctrl+Alt+Shift+W` | Next open window |
| `Ctrl+Alt+Shift+A` | Switch to the window that was just announced |

Every shortcut can be changed on the Settings page. If another program already
uses a shortcut, Tobi tells you which one. *Typing feedback* speaks each
letter or word as you type; it is off by default and never works in password
boxes. Each command speaks its result ("word 3 of 7: …", "row 2 of 5, column
1 of 3: …", "Last window").

*Since 0.3.0 (test candidate):* Tobi can *Announce notifications from other
applications* (off by default — only public content, never Tobi's own, never
a notification repeated within 10 seconds). *Start Tobi Screen* lets you
choose *When Tobi starts* (default), *Never*, or *When I sign in to Windows*
(Tobi is then registered in your own Windows sign-in items — no administrator
rights — and starts with its window hidden). With *Keep Tobi Screen running
after the main window is closed*, closing the window leaves Tobi Screen
running and puts a Tobi icon in the notification area next to the clock:
double-click it to open Tobi again, right-click it for *Open Tobi Assistant*,
*Stop Tobi Screen* and *Exit Tobi Assistant*. That menu works without Tobi's
speech or shortcuts, so you always have a way to stop Tobi Screen.

**Android.** Tobi never switches itself on. Settings → *Tobi Screen* → *Open
Android accessibility settings* → tap *Tobi Screen* → *Allow* → *Use Tobi
Screen*. To turn it off later, use the same Android settings page, or swipe
down then up twice in a row — TalkBack is never disabled and stays available.

| Gesture | Action (default) |
| --- | --- |
| Touch and drag | Hear what is under your finger |
| Swipe up / down | Next / previous item |
| Swipe right / left | Next / previous heading |
| Swipe right then left | Next link |
| Swipe up then down | Read the whole screen |
| Swipe down then up | Stop speech; twice within 5 seconds: stop Tobi Screen |
| Swipe left then right | Mute or resume |
| Double-tap | Activate the item |

Since 0.3.0 (test candidate) you can change what six of these gestures do:
Settings → *Tobi Screen* → *Gestures* → tap a gesture → choose an action
(next / previous item, heading, link, table, table row, table column, next
review unit, review next / previous, read the focused item, read the whole
screen, headings list, controls list, punctuation, verbosity). Three gestures
cannot be changed so there is always a way to silence or stop Tobi Screen:
*swipe down then up*, *swipe left then right* and *double-tap*. Assigning an
action that another gesture already has swaps the two. With *Next review
unit* (assign it to a gesture first) you can step through an item's text by
word or by character with the swipe up / down gestures. In a table or
spreadsheet, the table-row and table-column actions move between cells and
say "row 2 of 5, column 1 of 3: …". *Announce notifications* (off by default)
speaks notifications from other apps — public content only, never Tobi's own.

**Tobi Screen never speaks passwords** and **never records what you type**.
Typing feedback, if you switch it on, speaks a letter or word and then forgets
it.

## New in 0.3.0 — Windows interface corrections (test candidate)

These changes were found by rendering the real WPF windows on a Windows 11
machine (see `docs/WINDOWS-UI-CORRECTIONS.md`). They have **not** been tried
interactively with a keyboard, mouse or screen reader yet.

### Documents: reading-date filters

- **Reading dates…** (at the end of the filter row) shows or hides three
  date ranges: *Imported from*, *Last opened from* and
  *Read on from*. They occupy their own row under the type/status/sort filters,
  and each complete range (label, both dates) moves to the next line as a
  whole when the window is narrow — a label is never separated from its
  dates.
- Each date field is a standard Windows date picker: type a date in your
  short date format (the field's help text tells you the format) or Tab to
  the **Show calendar** button and press it to pick a date. Dates and the
  "Select a date" placeholder never wrap; the calendar button is the full
  height of the field at its right edge.
- **Both end dates are inclusive:** "Read on from 2 Jan to 2 Jan" shows
  documents read on 2 January, including one read at 23:59.
- A range whose second date is before its first is **never applied
  silently**: both fields get a red border marked "Invalid date range", the
  message "Read on dates: The “to” date (2 Jan 2027) is before the “from”
  date (10 Jan 2027)." is announced, and the list keeps its previous content
  until the range is corrected or **Clear filters** is used.

### Collapsible navigation (left side of the window)

- The **Navigation** button at the left of the status bar, or **Ctrl+B**,
  cycles three states: *expanded* (full labels), *compact* (a narrow rail
  with short labels) and *hidden*. **Ctrl+Shift+B** expands the navigation
  again from any state.
- The content area takes the released width at once. The state you leave it
  in is remembered for the next start.
- Each change is spoken ("Navigation expanded.", "Navigation compact.",
  "Navigation hidden. Press Control B to show it again.") and the button's
  status reads the current state for screen readers.
- Hidden navigation cannot trap the keyboard: the navigation buttons are
  removed from the Tab order and focus moves to the page content.

### Reader: collapsible controls and distraction-free reading

- **Playback panel** (follow reading, return to position, sentence,
  paragraph and page buttons, speed): collapse or expand it with the
  **Hide playback controls** / **Show playback controls** button at the
  right of the playback bar or with **Ctrl+Shift+P**. A compact **Play/Pause**, **Stop**, position text and
  the expand button always remain.
- **Original view page and zoom controls**: the **Hide page controls** /
  **Show page controls** button at the right of the Original view's bottom
  bar, or **Ctrl+Shift+O**, collapses or expands the previous/next page and
  zoom buttons. The page label stays visible.
- **Distraction-free reading** (**More → Distraction-free reading** in the
  toolbar, or **Ctrl+Shift+D**) hides the toolbar, search and view controls
  and leaves only the text with play/pause, stop and an **Exit
  distraction-free** button. **Esc** leaves it.
- Collapsing any panel, or entering distraction-free mode, never stops
  speech, moves the reading position or clears the highlighted sentence.
  The collapsed/expanded state of both panels is remembered.

### Reader: the Original view follows the reading

- With **Follow reading** switched on, the Original view always shows the
  page that is being read. When reading moves to page 2, the original of
  page 2 appears; the page label reads "Original view: Page 2 of 2".
- Browsing with **Previous page** / **Next page** in the Original view is
  *your* browsing: the view stays on the page you
  chose, the label says "Viewing page 1 of 2 — reading is on page 2", and a
  **Return to reading page** button appears. Reading that comes back to the
  page you are looking at resumes following automatically; switching Follow
  reading off and on also returns to the reading page.
- Until you zoom yourself, each page opens **fitted to the width of the
  view** instead of at its raw size behind a horizontal scrollbar. **Fit
  page** returns to that behaviour after zooming.

### Small windows and high display scaling

- The window can now be as small as 940 × 480, so it fits a 1080p display at
  200 % scaling (about 960 × 540 of usable space) where the status bar with
  the talk button previously fell off the screen.
- On a short window the Documents page keeps one full document row in the
  list and the whole page scrolls; whatever you move the keyboard focus to
  is brought into view. For a longer list press **Ctrl+B** (narrower
  navigation) or **Hide reading dates**.
- In the reader, collapsing the playback panel (**Ctrl+Shift+P**) keeps at
  least 200 pixels of text visible at the minimum window size.
- The **Font scale** setting (Settings → Appearance) is now applied to the
  whole interface at once; previously it was saved but never used.

## New in 0.1.3

- **Court documents reconstruct accurately.** Numbered clauses ("1.",
  "10.", "2.1", "12(a)", "(a)", "(iii)") are each read as their own item —
  none merged, none lost — and hanging-indent continuation lines stay
  inside their clause. Centered court headings ("IN THE HIGH COURT OF
  GHANA…") and party rows ("… PLAINTIFF / … DEFENDANT") are kept separate.
  Wrapped citations such as "…section / 5(1) of the Act" are no longer
  mistaken for new clauses. Hyphenated words are NEVER rewritten: a word
  split across lines keeps its hyphen exactly as printed.
- **Mixed documents show everything.** Pages that combine real text with
  text inside images (stamps, scans embedded in PDFs) previously hid the
  image text in Reading view; it is now read in position, without
  duplication.
- **Speech reliability.** If the speech engine ever accepts a sentence but
  produces no sound, Tobi now detects it (timeout watchdog), says "The
  speech engine stopped responding", and keeps your place — reading never
  freezes silently again. Very long sentences are split at natural points
  so no sentence is too long for the engine. A call pausing reading
  resumes automatically when the call ends. The Settings diagnostics panel
  adds the audio route (speaker/wired/Bluetooth), audio-focus state and the
  last engine error.
- **Cancel an import.** While a document is being recognized, a Cancel
  button appears; cancelling removes the partial document cleanly.
- **Male and female voices.** Settings → Speech → Voice preference offers
  System default / Male / Female on both platforms. Windows uses the real
  gender reported by installed voices; Android uses the gender your speech
  engine reports. If a preference is not available on the device it is
  shown switched off with an explanation — Tobi never fakes a voice gender
  by changing pitch.
- **Original view shows the true original** for photographed documents too
  (previously the contrast-enhanced copy was shown).
- **Windows toolbar fix:** long document titles no longer push the
  Reading/Original view controls off screen — the title truncates visually
  while its full name stays available to screen readers; secondary actions
  (bookmarks, reprocess, export, share) live in the More menu.
- **This is a TEST CANDIDATE release**: please run the checks in
  docs/ACCESSIBILITY-TESTING-REPORT.md §1C (audible male/female voice,
  offline reading, upgrade) before relying on it.

## New in 0.1.2

- **Much more accurate document text.** A layout-aware engine now
  reconstructs documents: two-column pages are read column by column, tables
  keep their rows and cell boundaries, headings and numbered clauses are
  recognized, and Ghanaian names, amounts, dates and citations survive
  exactly. Pages whose embedded text layer is broken are automatically
  re-read with character recognition and the event is announced.
- **Two synchronized views.** Reading view shows structured text (choose the
  font, size and line spacing in Settings); Original view shows the original
  page with zoom and a highlight over what is being read when coordinates
  allow. Switch in the reader toolbar.
- **Reprocess document** (Reader > More / Reprocess): re-extracts an existing
  document with the current engine. Your file, bookmarks and reading history
  are kept; bookmarks move to the nearest matching sentence.
- **Follow reading** (on by default) keeps the spoken sentence on screen and
  never steals screen-reader focus; **Return to current reading position**
  jumps back after manual scrolling.
- **My Documents search and history**: search titles, original file names and
  the text INSIDE documents; filter by type, status (unread/in
  progress/completed), bookmarks and import/opened/READING dates; sort four
  ways; Clear filters resets everything. Your reading dates are remembered,
  so a document can be found from any day you actually read it.
- **Redesigned look** on Android and Windows: light, dark and high-contrast
  themes, clearer navigation, a dedicated playback bar, and a first-run
  welcome. On Android, Settings > Speech now has **Test voice** with a
  diagnostics panel (engine, language data, voice, media volume) plus an
  **Install voice data** button — run it if reading is ever silent.
- Camera capture ends with two evenly sized buttons: **Take photo** and
  **Read pages** (stacked at very large text sizes).

## New in 0.1.1

- **Share into Tobi (Android):** from WhatsApp, Gmail or your file manager,
  choose Share → Tobi Assistant for any PDF or photo. You can also set Tobi
  as the Open With app for PDFs. Tobi announces progress and opens the
  document when ready.
- **Confidence warnings:** when a page was recognized with low confidence,
  Tobi tells you as you reach it. Import completion also summarizes
  unreadable or empty pages — nothing is skipped silently.
- **Offline voices (Android):** Settings has "Use offline voices only"
  (on by default). Tobi refuses voices that need the internet, tells you
  when it substitutes an offline one, and explains clearly if none exists.
- **In-app Help:** "Help and quick start" on the Home screen of both apps —
  a full screen-reader-friendly guide.
- **Better exports:** searchable PDFs now preserve Ɛ, Ɔ, ¢, quotes and
  accented letters, never drop characters to fit a line, and keep the whole
  page image even for landscape documents.
- **Password-protected PDFs:** Tobi now says clearly that a PDF is
  password-protected instead of calling it damaged.
- **Windows storage:** documents moved from roaming to local AppData on
  first launch; nothing is lost and Tobi announces the move.

## Answers to common questions

- **Does it need the internet?** No. Recognition, reading, search, export —
  all offline, on both platforms.
- **Will it work with my screen reader?** TalkBack on Android;
  Narrator/NVDA/JAWS on Windows. Tobi complements your screen reader; it
  does not replace it.
- **Ghanaian spellings (Ɛ, Ɔ)?** Recognized text keeps them; PDF export
  transliterates to E/O so every PDF reader can render the text layer.
- **Something went wrong.** Every error is spoken and displayed; nothing
  fails silently. If a page recognizes poorly, retake the photo with more
  light or import a clearer copy.


## Find source passages offline

Open any imported document, then choose **More → Document insights (offline)**.
Enter a short question or related words, such as `rent payment due`, and choose
**Find passages**. Results are excerpts of the existing reading text ranked by
the number of search terms they contain. Each shows the page and paragraph,
the number of matched terms, and a low-confidence OCR warning where applicable.
Choose **Open page …, paragraph …** to jump to the exact indexed sentence.
Use **Page openings** to browse a sample across readable pages. The result
reports how many pages lack extracted sentences and how many have low OCR
confidence. It does not generate conclusions or a legal summary, and no search
result proves that something is absent from the original. No document text is
uploaded. This feature remains a QA candidate until real device and screen-reader
acceptance is completed.

## Page appearance (offline)

In Original view, choose **Page appearance**. Tobi samples pixels of the
currently displayed page, speaks its orientation, rendered dimensions, broad
color categories, and near-black/near-white percentages, and displays the same
report. This is a measured visual aid, not AI object/face/currency recognition,
lighting diagnosis, scene identification or navigation guidance. It never
opens another page or uploads an image. The report may reflect the rendered or
stored page rather than the physical scene. Device and screen-reader acceptance
remain pending.

Liblouis distribution and replacement instructions: [LIBLOUIS-DISTRIBUTION.md](LIBLOUIS-DISTRIBUTION.md). Physical Braille-reader/device acceptance remains required.
