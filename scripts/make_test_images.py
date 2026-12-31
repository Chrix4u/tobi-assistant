#!/usr/bin/env python3
"""Generates synthetic OCR test images for Tobi Assistant QA (directive §8).

All content is synthetic — no real case data. Output: tests/fixtures/*.png
plus JPEG pages used by the PDF fixture generator.
Run from the repository root:  python3 -I scripts/make_test_images.py
"""
import os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
OUT = os.path.join(REPO, "tests", "fixtures")
os.makedirs(OUT, exist_ok=True)

JUDGMENT = """IN THE HIGH COURT OF THE REPUBLIC OF GHANA
SYNTHETIC JUDGMENT FOR ACCESSIBILITY TESTING
Suit No. J1/2026 (Synthetic)

2026, this 31st day of December

The plaintiff, a synthetic party, sued the defendant for breach of a
synthetic contract dated 1 January 2026. The defendant denied liability
and counterclaimed for a declaration of title to a synthetic parcel of
land at Test Plot 7.

The court has considered the evidence and the submissions of both
counsel. The burden of proof rests on the party who asserts. The
plaintiff proved the contract, its breach, and the loss suffered with
contemporaneous documents.

Accordingly judgment is entered for the plaintiff in the sum of
GH¢10,000.00 being general damages. Costs of GH¢2,000.00 are awarded
against the defendant in accordance with Rule 1 of the Synthetic Rules.

(Signed)
JUSTICE A. SYNTHETIC
JUDGE"""

TWO_COLUMN = "The left column discusses the first issue.\nIt wraps across several short lines.\nThe right column discusses the second issue.\nConclusions follow in each column."
TABLE = "Item\tQuantity\tUnit price\tTotal\nPrinting paper\t5\t20.00\t100.00\nToner cartridge\t2\t250.00\t500.00\nBinding combs\t50\t2.00\t100.00"

def load_font(size):
    for path in (
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
        "/usr/share/fonts/truetype/freefont/FreeSans.ttf",
    ):
        if os.path.exists(path):
            return ImageFont.truetype(path, size)
    raise SystemExit("No usable TrueType font found; install fonts-dejavu")

def render_text_image(text, size=(1650, 2200), font_size=42, columns=1, table=False):
    img = Image.new("RGB", size, "white")
    d = ImageDraw.Draw(img)
    font = load_font(font_size)
    y = 90
    x0 = 110
    max_w = size[0] - 2 * x0
    col_w = (max_w - 80) // columns
    col = 0
    for para in text.split("\n"):
        if para == "":
            y += font_size
            if y > size[1] - 120:
                col += 1
                y = 90
                if col >= columns:
                    break
            continue
        lines = para.split("\t") if table else [para]
        for line in lines:
            # wrap
            words = line.split(" ") if not table else [line]
            if table:
                cells = line.split("\t")
                x = x0 + col * (col_w + 80)
                d.text((x, y), "   |   ".join(cells), font=font, fill="black")
                y += int(font_size * 1.6)
                continue
            current = ""
            for word in words:
                trial = (current + " " + word).strip()
                if d.textlength(trial, font=font) > col_w:
                    d.text((x0 + col * (col_w + 80), y), current, font=font, fill="black")
                    y += int(font_size * 1.5)
                    current = word
                    if y > size[1] - 120:
                        col += 1
                        y = 90
                else:
                    current = trial
            if current:
                d.text((x0 + col * (col_w + 80), y), current, font=font, fill="black")
                y += int(font_size * 1.5)
    return img

def main():
    # 1. Clean single-column scan
    clean = render_text_image(JUDGMENT)
    clean.save(os.path.join(OUT, "clean_text.png"))
    clean.convert("RGB").save(os.path.join(OUT, "clean_text.jpg"), quality=90)

    # 2. Rotated ~8 degrees (skewed scan)
    rotated = clean.rotate(-8, expand=True, fillcolor="white", resample=Image.BICUBIC)
    rotated.save(os.path.join(OUT, "rotated_text.png"))

    # 3. Low contrast (faded photocopy)
    faded = Image.new("RGB", clean.size, "white")
    faded.paste(clean, (0, 0))
    faded = Image.eval(faded, lambda p: 235 - (235 - p) // 4)  # crush the range
    faded.save(os.path.join(OUT, "low_contrast.png"))

    # 4. Blurred (poor focus)
    clean.filter(ImageFilter.GaussianBlur(1.8)).save(os.path.join(OUT, "blurred.png"))

    # 5. Two-column layout
    render_text_image(TWO_COLUMN, columns=2).save(os.path.join(OUT, "two_column.png"))

    # 6. Table
    render_text_image(TABLE, font_size=38, table=True).save(os.path.join(OUT, "table.png"))

    # 7. Degenerate inputs
    open(os.path.join(OUT, "empty.png"), "wb").close()
    with open(os.path.join(OUT, "corrupt.png"), "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + os.urandom(2000))

    # Page JPEGs for the multipage scanned PDF fixture (3 distinct pages)
    for page in range(3):
        text = JUDGMENT + f"\n\nPAGE {page + 1} OF 3 (SYNTHETIC)\n" + (
            "Continuation paragraph with additional synthetic reasoning. " * 6
        ) if page else JUDGMENT
        img = render_text_image(text)
        img.convert("RGB").save(os.path.join(OUT, f"scanned_page_{page + 1}.jpg"), quality=85)

    print("fixtures written to", OUT)
    for name in sorted(os.listdir(OUT)):
        print("  ", name)

if __name__ == "__main__":
    main()
