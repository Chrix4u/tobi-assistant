# Document formats (TA-008) and access features (TA-011) — engineering note

Status: **implemented as a test candidate** (unit-tested on both platforms;
not yet exercised on a physical device).

## 1. Word, Excel, PowerPoint, HTML, EPUB and plain text (TA-008)

| Format | How | Reading units |
| --- | --- | --- |
| DOCX | ZIP + `word/document.xml`; paragraphs, styles (Title/Heading n → Heading), numbered paragraphs (ListItem), tables (one ListItem per row, cells joined with " \| ") | ~60 blocks per page |
| XLSX | `xl/workbook.xml` sheet names, `xl/sharedStrings.xml`, `xl/worksheets/sheetN.xml` (shared, inline and numeric cells) | one page per sheet, heading "Sheet: name", one ListItem per row |
| PPTX | `ppt/slides/slideN.xml` in numeric order | one page per slide; first text is the heading |
| HTML / HTM | block elements delimit paragraphs; headings and list items keep their role; `<script>`, `<style>`, `<noscript>` and `<head>` are skipped; entities decoded | ~60 blocks per page |
| EPUB | `META-INF/container.xml` → OPF → spine order → each XHTML chapter | one page per chapter, chapter title as heading |
| TXT / MD | blank-line paragraphs | ~60 blocks per page |

No third-party library is involved: a small tolerant XML scanner reads element
names and text only. Nothing in a file is executed, no macros run, no links
are followed, no network is touched. Malformed or empty files produce a spoken
warning instead of a crash; the original file is preserved for re-export.

Both importers (Windows "Open document", Android file picker and share/Open
With) now accept these types; the reader announces headings and list items
because every block carries its role into the existing layout model.

**Limits (honest):** legacy `.doc/.xls/.ppt` (binary) are not read; tracked
changes, comments, footnotes, text boxes and images inside Office files are
ignored; spreadsheet formulas are read as their cached values; EPUB books with
DRM are refused by the zip reader with a warning. Rich text formatting (bold,
italics) is not announced.

## 2. Low-vision magnifier on Android (TA-011 "Access")

`MagnifierScreen` (Home → Magnifier): the camera preview with a zoom slider
(1×–5×, no pinch gesture needed), **Invert colours** and **Grayscale** contrast
filters, a torch toggle and front/back camera switching. Frames stay on the
device and nothing is saved; the camera permission is requested only when the
magnifier is opened.

**Limits:** Windows has no magnifier (Windows' built-in Magnifier remains the
recommendation); no freeze-frame or saved photos yet.

## 3. Education Edition and further localisation

Not implemented. The strings are English; Ghanaian English needs no separate
translation, but Twi/Ewe/Ga/Fante translations and a Ghanaian Braille table
(see `BRAILLE-EVALUATION.md`) remain open under TA-011.

## 4. Manual acceptance (NOT YET PERFORMED)

| # | Step | Expected |
| --- | --- | --- |
| F1 | Import `tests/fixtures/formats/sample.docx` on Windows and Android | Title "sample"; "Lease Agreement" and "1. Parties" announced as headings; numbered items as list items; the table rows read "Item \| Amount" |
| F2 | Import `sample.xlsx` | Two pages: "Sheet: Rent" and "Sheet: Notes"; rows read cell by cell |
| F3 | Import `sample.epub` | Two chapters; the spoken summary mentions the missing chapter |
| F4 | Import a real 20-page contract in `.docx` from the pilot user | Reading order and headings match the Word document; search finds a clause |
| M1 | Home → Magnifier; allow the camera | Live preview; slider zooms and announces "Zoom 2.5 times" |
| M2 | Toggle Invert colours | Colours invert immediately |
| M3 | Torch on | LED lights (back camera only) |
