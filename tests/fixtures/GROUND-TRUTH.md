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
