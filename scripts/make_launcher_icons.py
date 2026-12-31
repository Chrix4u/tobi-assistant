#!/usr/bin/env python3
"""Generates the Tobi Assistant launcher icons (all densities).
Motif: an open book with a speech dot on the Tobi blue brand background.
Output: apps/android/app/src/main/res/mipmap-*/
Run from anywhere: paths are resolved relative to this script."""
import os
from PIL import Image, ImageDraw

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
OUT = os.path.join(REPO, "apps", "android", "app", "src", "main", "res")
BG = (26, 86, 160, 255)        # tobi blue
FG = (255, 255, 255, 255)      # white
YELLOW = (245, 194, 17, 255)   # accent

def draw_icon(size: int) -> Image.Image:
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    s = size / 108.0  # adaptive-icon 108dp coordinate space
    d.rounded_rectangle([4 * s, 4 * s, 104 * s, 104 * s], radius=18 * s, fill=BG)
    cx = 54 * s
    book_top, book_bot = 38 * s, 74 * s
    d.polygon([(cx - 2 * s, book_top + 4 * s), (cx - 26 * s, book_top - 2 * s),
               (cx - 26 * s, book_bot), (cx - 2 * s, book_bot + 5 * s)], fill=FG)
    d.polygon([(cx + 2 * s, book_top + 4 * s), (cx + 26 * s, book_top - 2 * s),
               (cx + 26 * s, book_bot), (cx + 2 * s, book_bot + 5 * s)], fill=FG)
    d.line([(cx, book_top + 4 * s), (cx, book_bot + 5 * s)], fill=FG, width=max(1, int(3 * s)))
    r = 6 * s
    d.ellipse([cx - r, book_top - 14 * s, cx + r, book_top - 14 * s + 2 * r], fill=YELLOW)
    return img

def main():
    sizes = {"mipmap-mdpi": 48, "mipmap-hdpi": 72, "mipmap-xhdpi": 96,
             "mipmap-xxhdpi": 144, "mipmap-xxxhdpi": 192}
    for folder, px in sizes.items():
        path = os.path.join(OUT, folder)
        os.makedirs(path, exist_ok=True)
        draw_icon(px).save(os.path.join(path, "ic_launcher.png"))
        draw_icon(px).save(os.path.join(path, "ic_launcher_round.png"))
    print("icons written to", OUT)

if __name__ == "__main__":
    main()
