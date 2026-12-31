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
