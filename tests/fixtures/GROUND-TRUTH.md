# Fixture ground truth — for on-device OCR acceptance (directive §8)

These files are synthetic. A device-side acceptance run imports each fixture
through Tobi Assistant and compares recognized text against the strings
below (normalize case/whitespace; require ≥85% token overlap for "pass" on
clean inputs).

| Fixture | Type | Expected outcome |
| --- | --- | --- |
| `clean_text.png` | Clean synthetic judgment | Recognizes: "IN THE HIGH COURT OF THE REPUBLIC OF GHANA", "SYNTHETIC JUDGMENT FOR ACCESSIBILITY TESTING", "GH¢10,000.00", "JUSTICE A. SYNTHETIC" |
| `rotated_text.png` | Same, rotated ~8° | Recognizes most of the above; skew is expected to degrade some words (records the baseline for TA-002 skew correction) |
| `low_contrast.png` | Range-crushed (faded look) | The contrast enhancer should recover "THE PLAINTIFF" and "GH¢2,000.00" |
| `blurred.png` | Gaussian blur r≈1.8 | Partial recognition acceptable; must not crash; must not fabricate full clean text |
| `two_column.png` | Two columns | Both columns' phrases found: "first issue", "second issue"; reading order reported per column |
| `table.png` | Table rows | Rows recognize with pipe/spacing preserved reasonably; "250.00" present |
| `empty.png` / `empty.pdf` | 0 bytes | Spoken error: file is empty or unreadable; no crash |
| `corrupt.png` / `corrupt.pdf` | Truncated garbage | Spoken error: file appears damaged; no crash |
| `native_text.pdf` | 2 text pages | Direct extraction, no OCR needed: "IN THE HIGH COURT OF THE REPUBLIC OF GHANA", "GH¢10,000.00", "Page two" on page 2 |
| `multipage_scanned.pdf` | 3 image-only pages | Every page routed to OCR; page 3 contains "PAGE 3 OF 3 (SYNTHETIC)" |
| `mixed.pdf` | text + image + text | Page 1 & 3 extract natively; page 2 OCR; "Final page" found on page 3 |
| `large_text.pdf` | 100 text pages | Imports end-to-end; reader navigates page 50 → "PAGE 50 OF 100"; search "fox" finds hits |

Full text of the synthetic judgment used for image fixtures is printed by
`scripts/make_test_images.py` (constant `JUDGMENT`).

## TA-001B P0-06 additions

| Fixture | Type | Expected outcome |
| --- | --- | --- |
| `legal_court.pdf` | Native-text writ of summons (owner's screenshot structure, synthetic parties) | Headings separate and ordered: "IN THE HIGH COURT OF GHANA", "HOLDEN AT ACCRA", "SYNTHETIC WRIT OF SUMMONS SUIT NO. T/1/2027" (one heading block), "BETWEEN" separate. Party rows separate blocks: "KOFI MENSAH" + "PLAINTIFF", "AMA BOAKYE" + "DEFENDANT". Clauses 1, 2, 3, 10, 11, 12 and sub-clauses (a), (b), (c), (i), (ii) each their own list item — none merged, none missing; clause 1's continuation "sum of GH¢12,500.00 … purchase price." stays INSIDE clause 1; (a)'s continuation "which the defendant has failed to complete;" stays inside (a). Exact strings preserved: "GH¢12,500.00", "GH¢50.00 paid on 3 April 2024", "12.5 per cent per annum from 12 March 2024", "Test Plot 7", "12th day of January 2027". |
| `multicolumn.pdf` `table.pdf` `slides.pdf` `legal.pdf` `broken_layer.pdf` | 0.1.2 layout set | Unchanged expectations (see docs/TEST-RESULTS.md §1); regenerated binaries are byte-compatible in content |

Automated ground truth for `legal_court.pdf` is asserted by
`TextLayoutEngineTests.Court_fixture_headings_parties_and_clauses_reconstruct_exactly`
(.NET) and `TextLayoutEngineTest.court_structure_reconstructs_exactly` (Kotlin
twin) — the device run verifies the same outcome through the real importer.

## Format fixtures (`tests/fixtures/formats/`, TA-008)

Generated minimal files (Python `zipfile`), fictional Ghanaian content. Expected
extraction is asserted exactly in `RichTextExtractorTests.cs` and
`RichTextExtractorTest.kt`.

| File | Content | Expected |
| --- | --- | --- |
| `sample.docx` | Title "Lease Agreement", Heading 1 "1. Parties", one paragraph, three numbered items (one with GH¢), a 2×2 table, a tab run | 9 blocks: Heading, Heading, Paragraph, 3 × ListItem, 2 table rows as ListItem ("Item \| Amount", "Rent \| 2,000.00"), Paragraph "After a tab" |
| `sample.xlsx` | Sheet "Rent" (shared strings, numbers, inline string) and "Notes" | "Sheet: Rent" + 3 rows; "Sheet: Notes" + "Kept for & signed" |
| `sample.pptx` | 2 slides | "Slide 1"/"Slide 2", first paragraph of each slide is a Heading |
| `sample.html` | title, heading, inline markup, list, table, `<script>` | 7 blocks; script and style content never extracted |
| `sample.epub` | container → OPF (title "Tenancy Handbook", 2 chapters + 1 missing spine item) | 2 pages "Chapter One"/"Chapter Two" (title from `<title>`, duplicate h1 not repeated), warning "A chapter listed in the book was not found." |
| `sample.txt` | two paragraphs | 2 Paragraph blocks |
