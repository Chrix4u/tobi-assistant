# Braille — TA-004 / TA-005 engineering evaluation

Status: **implemented as a test candidate.** The translator, editor, learning
module and display contract are in the repository and unit-tested on both
platforms (the translator cell-for-cell against a reference corpus). Nothing
here has been used with a physical Braille display or by a Braille reader yet.

## 1. Liblouis evaluation (directive TA-004)

| Aspect | Finding |
| --- | --- |
| What it is | The reference open-source Braille translator/back-translator (C library, used by NVDA, BrailleBack, BRLTTY and embosser tools). ~490 tables: contracted and uncontracted codes for many languages, math (Nemeth, UEB math), computer Braille. |
| Licence | **LGPL-2.1-or-later** (`liblouis/liblouis.h`: "GNU Lesser General Public License … either version 2.1 of the License, or (at your option) any later version"). Dynamic linking from a closed-source app is permitted by the LGPL, but shipping the library still obliges Lightworld to ship its licence text, offer the library's source, and allow replacement of the library file. **That is a legal decision for Lightworld Technologies**, exactly like the eSpeak NG decision recorded in `SPEECH-FALLBACK-EVALUATION.md`. |
| Decision | **Not bundled.** Tobi ships a pure, licence-free translator for the codes a blind lawyer needs every day (uncontracted English Grade 1 and 8-dot computer Braille) and an optional adapter that loads liblouis at run time when the owner places it in the app's `liblouis` folder (or names the folder in the `TOBI_LIBLOUIS` environment variable). |
| What the adapter adds | Contracted Grade 2 (`en-ueb-g2.ctb`), UEB with math symbols (`en-ueb-math.ctb`), Standard English Braille Grade 2 (`en-GB-g2.ctb`), and every other liblouis table. Verified in this environment: the adapter was run against a locally built liblouis (see §5). |
| Android | The adapter is .NET-only. Using liblouis on Android needs a native `.so` build (NDK) and JNI binding; deferred with the bundling decision. The pure translator covers Android. |
| Why the tables were still used | The **dot patterns** (facts of the UEB standard and of the North American Braille Computer Code) were extracted from the liblouis table files by `tools/gen-braille-tables.py`; only the numeric facts are committed, no table text. The generator is in the repository for re-generation. |

## 2. What is implemented (code-audited)

| Capability | Windows | Android | Core |
| --- | --- | --- | --- |
| Text → Braille, UEB Grade 1 (uncontracted) | ✅ Braille view → Write | ✅ Braille → Write | `BrailleTranslator` (C# + Kotlin twin): number sign and numeric mode (`12,500.00`, `1 a`, `3D`), the three capital signs (single `6`, word `6-6`, passage `6-6-6` + terminator `6-3`), letter indicator after digits, opening/closing quotes, question mark in context, multi-cell symbols (`$ % € £ © …`), accented Latin letters |
| Text → Braille, 8-dot computer Braille (NABCC) | ✅ | ✅ | one cell per ASCII character, case-sensitive (dot 7 = capitals) |
| Braille → text (back-translation) | ✅ | ✅ | deterministic for Grade 1 text and computer Braille; contracted text is **not** back-translated without liblouis |
| Unicode Braille I/O | ✅ | ✅ | `U+2800 + mask` ↔ cell masks (bit 0 = dot 1 … bit 7 = dot 8) |
| BRF export / import | ✅ Save dialog, batch | ✅ share as file | Braille ASCII (one ASCII character per cell through the computer-Braille table), CRLF lines, form feed per page |
| PEF export | ✅ | ✅ | PEF 1.0: `pef version="2008-1"`, namespace `http://www.daisy.org/ns/2008/pef`, mandatory `dc:format` and `dc:identifier`, `volume cols rows rowgap duplex`, rows of Unicode Braille patterns |
| Batch conversion | ✅ "Convert all my documents" → one BRF + one PEF per document | per-text | |
| Braille editor | ✅ six-key Perkins input (F D S J K L = dots 1–6, A = 7, `;` = 8; hold and release to finish a cell) + clickable dots | ✅ six-dot on-screen keyboard (tap dots, then "Finish cell"; multi-touch works) | `BrailleEditorModel`: the typist uses real UEB mechanics — number-sign chord, capital-sign chord, a–j cells as digits |
| Learning module | ✅ Learn tab | ✅ Learn tab | `BrailleCourse` (alphabet, numbers, punctuation, signs, words) + `BrailleTutor` (wrong chord repeats the exercise with its hint) |
| Refreshable Braille display | ✅ simulated 20-cell display with line keys | core only | `IBrailleDisplay`, `SimulatedBrailleDisplay`, `BrailleDisplayRouter` (window, cursor, routing keys, dot keys, bars) |

## 3. Deliberate scope limits (honest list)

- **Contracted (Grade 2) Braille is not produced by the built-in translator.**
  It needs the full contraction rule set (≈3 900 rule lines in the reference
  table); that is exactly liblouis's job. Without liblouis, Tobi writes
  Grade 1, which every Braille reader can read.
- **Ghanaian letters ɛ, ɔ, Ɛ, Ɔ and ₵ have no verified Braille cell** in the UEB
  reference tables. Tobi does **not** invent patterns: it lists them as
  unmapped, leaves them out of the cells and says so on screen ("No Braille
  cell yet for: ɛ ɔ"). A Ghanaian Braille authority table is needed (TA-011).
- **No physical Braille display is supported.** The contract, simulated device
  and router are tested; a hardware adapter (HID/BRLTTY/Bluetooth) and real
  device testing come next. No compatibility is claimed for any product.
- **Math Braille (Nemeth)**: not in the built-in translator; available through
  the liblouis adapter (`en-ueb-math.ctb`).
- **BRF line width/page size** are fixed at 40 cells × 25 lines (the common
  embosser default); a per-embosser setting is a later increment.
- **Back-translation is Grade 1 only**; a Grade 2 document needs liblouis.

## 4. Privacy

Nothing in the Braille module touches the network, stores text anywhere except
files the user explicitly exports, or logs content.

## 5. Verification

| Check | Result |
| --- | --- |
| Reference corpus | `tests/fixtures/braille/ueb-g1-oracle.json`: **107 strings → cell masks produced by liblouis `en-ueb-g1.ctb`** (built from source in the build sandbox, liblouis commit `f1aacd8`, 3 December 2026). The pure translator is asserted cell-for-cell equal on .NET and on the Kotlin twin. Tabs and line breaks are excluded (Tobi treats a tab as a blank cell and a line break as paragraph structure; the reference emits cells for both). |
| .NET | `BrailleTranslatorTests` (13) + `BrailleDisplayTests` (3) + `LiblouisAdapterTests` (1, **skipped unless liblouis is present**; it was run for real here with `TOBI_LIBLOUIS` set: Grade 2 output shorter than Grade 1 and round-trips; Grade 1 output identical to the pure translator) |
| Kotlin | `BrailleCoreTest` (13) + `BrailleDisplayTest` (3) |
| Manual | **Not performed**: no physical display, no Braille reader trial, no embosser output check. |

Procedure for the owner (required before calling Braille support accepted):

| # | Step | Expected |
| --- | --- | --- |
| B1 | Windows → Braille → Write; focus Perkins keyboard, then hold **F + J** (dots 1 and 4) together and release | The cell ⠉ (c) appears; "c" is spoken |
| B2 | Hold **J + K** (dots 4 and 5) together and release | ⠘ appears with an empty print reading (it is a prefix sign); nothing is spoken |
| B3 | Type "hello" by chords: ⠓ (F+D+K = dots 1,2,5), ⠑ (F+K = 1,5), ⠇ (F+D+S = 1,2,3), ⠇, ⠕ (F+S+K = 1,3,5) | Display shows ⠓⠑⠇⠇⠕; print reading "hello" |
| B4 | Press Space | A blank cell is added |
| B5 | Export as BRF and as PEF; open the BRF in a Braille editor (e.g. Duxbury or BrailleBlaster) | Cells match the display; PEF opens as a 40×25 page |
| B6 | "Convert all my documents" into an empty folder | One `.brf` and one `.pef` per document; the spoken summary reports any unmapped characters |
| B7 | Android → Braille: tap dots 1 and 4, press "Finish cell" | ⠉ appears; "c" is spoken |
| B8 | Learn tab: lesson "Numbers", answer digit 3 with dots 1 and 4 | "Correct" and the next exercise; a wrong chord repeats the hint |

## 6. Sources consulted

- liblouis source and tables (GitHub, commit `f1aacd8`): `liblouis/liblouis.h` (licence), `tables/en-ueb-chardefs.uti`, `tables/latinLetterDef6Dots.uti`, `tables/text_nabcc.dis`, `tables/en-ueb-g1.ctb` (indicator definitions `numsign 3456`, `capsletter 6`, `begcapsword 6-6`, `endcapsword 6-3`, `nocontractsign 56`).
- PEF 1.0 specification (braillespecs.github.io/pef): namespace, version, mandatory metadata, row encoding.

## 7. Input and export integrity follow-up

The 0.3.0 review reproduced three core regressions: releasing all Perkins
keys erased the chord before commit, computer Braille could be written
as a misleading BRF, and standard uppercase BRF was interpreted as
eight-dot computer Braille. Backspace also failed to reset literary
numeric state on a blank or preserve Android computer-Braille capitals.

This follow-up accumulates keyboard dots until final release, scopes
Perkins shortcuts to a dedicated focusable input (Tab leaves it), lets
Windows dot buttons toggle before Finish cell, and gives Android a
mode-specific editor, revision updates after editing and all eight dots
in computer mode. Export uses the actual committed cells, even a
standalone prefix, rather than re-translating the approximate print text.

BRF uses standard six-dot ASCII (uppercase A–Z); lowercase legacy
letters remain readable. All 64 masks round-trip, and cells with dots
7 or 8 are refused with a direction to PEF, which preserves them.
Page dimensions are bounded; incomplete batch translation is refused,
rather than silently omitting unsupported print characters. Batch file
names include the document ID and existing files are not overwritten.

Manual Windows/Android checks: focus the Perkins keyboard, hold F+J
then release to type c; Tab to a button and use Space normally; toggle
dots 1+4 and Finish cell; on Android immediately verify visible text
updates and that switching to Computer Braille exposes dots 7–8. Type
A in eight-dot mode, delete a subsequent cell, verify A remains.
Export a lone capital sign as BRF and inspect its cell, then export
eight-dot cells as PEF and confirm that BRF refuses them with an
accessible message. These checks remain open until performed on hardware.
Liblouis bundling, certified contracted/math translation and physical
display support remain separate.

## 8. Independent text conversion

Braille → Convert on both platforms now offers two-direction offline conversion of pasted print text and Unicode Braille with explicit code selection. Input is bounded at 50,000 UTF-16 characters; the UI invalidates results on changes to avoid exporting stale data. The forward preview names unsupported characters and blocks incomplete exports and the reverse preview expressly requires checking against the original. All leading, interior and trailing paragraph breaks survive the translation. No cloud service or liblouis bundle is involved. Contracted Grade 2, mathematical Braille and hardware acceptance remain open.


## 9. Approved Liblouis integration (current candidate)

The product owner approved compliant bundling. The pinned 3.40.0 engine uses
the actual native widechar ABI, Unicode dot mode both ways, reviewed English
UEB Grade 1 and Grade 2 tables, and corresponding source/licenses in both
packages. See [LIBLOUIS-DISTRIBUTION.md](LIBLOUIS-DISTRIBUTION.md). Earlier
unbundled descriptions above are historical. Contracted text and the linear
maths fixture are tested against the real native library; physical acceptance,
other national languages, and more complex mathematics remain open.
