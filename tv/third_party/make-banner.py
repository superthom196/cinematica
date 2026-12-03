#!/usr/bin/env python3
"""Draws the TV banner (res/drawable-*/banner.png): the logo on its white
tile, then CINEMATICA in Roboto Bold capitals, on the app's charcoal, at every density up to
1280x720. PNGs, not a vector: Projectivy keeps its own copy of a banner and blurred a vector one.

    python3 tv/third_party/make-banner.py /path/to/Roboto-Bold.ttf

Needs Pillow. The logo is cinematica-logo.svg, redrawn here with Pillow's shapes (no SVG
renderer needed), four times over size and then scaled down for smooth edges.
"""
import math
import os
import sys

from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "app", "src", "main", "res")
SIZES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
BACKGROUND = (0x18, 0x18, 0x18)
TEXT = (0xF5, 0xF5, 0xF5)
INK = (0x11, 0x11, 0x11)
WHITE = (0xFF, 0xFF, 0xFF)
OVER = 4
# How much the drawing is enlarged on its tile (cinematica-logo.svg has the same).
ZOOM = 1.2


def ellipse_arc(cx, cy, rx, ry, a0, a1, steps=180):
    """Points along an ellipse from angle a0 to a1 (degrees, y down, 0 = right, 90 = bottom)."""
    return [(cx + rx * math.cos(math.radians(a0 + (a1 - a0) * i / steps)),
             cy + ry * math.sin(math.radians(a0 + (a1 - a0) * i / steps))) for i in range(steps + 1)]


def logo_tile(size):
    """The logo on its white tile, size x size pixels, drawn OVER times bigger and scaled down."""
    s = size * OVER / 512
    img = Image.new("RGBA", (size * OVER, size * OVER), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    # The drawing, enlarged about its middle so it fills its tile.
    zx = lambda x: ((x - 256) * ZOOM + 256) * s
    zy = lambda y: ((y - 258) * ZOOM + 258) * s
    p = lambda pts: [(zx(x), zy(y)) for x, y in pts]
    disc = lambda x, y, r: [zx(x - r), zy(y - r), zx(x + r), zy(y + r)]
    d.rounded_rectangle((0, 0, size * OVER - 1, size * OVER - 1), radius=96 * s, fill=WHITE)
    # The can's open top: the outer rim, its opening in white.
    d.polygon(p(ellipse_arc(256, 268, 150, 56, 0, 360)), fill=INK)
    d.polygon(p(ellipse_arc(256, 268, 122, 42, 0, 360)), fill=WHITE)
    # The reel, edged in white, its windows and hub.
    d.ellipse(disc(256, 218, 114), fill=WHITE)
    d.ellipse(disc(256, 218, 108), fill=INK)
    for (x, y, r) in [(256, 160, 23), (311, 200, 23), (290, 265, 23), (222, 265, 23), (201, 200, 23), (256, 218, 9)]:
        d.ellipse(disc(x, y, r), fill=WHITE)
    # The can's front over the reel's foot: an edge of white, then the drawing. Its outline runs
    # from the rim's left end along the rim's front (lower) half to the right, then back along the base.
    top_front = [(256 + 150 * math.cos(math.radians(180 - i)), 268 + 56 * math.sin(math.radians(180 - i))) for i in range(181)]
    base = [(256 + 150 * math.cos(math.radians(i)), 356 + 56 * math.sin(math.radians(i))) for i in range(181)]
    outline = p(top_front + base)
    d.polygon(outline, fill=WHITE)
    d.line(outline + outline[:1], fill=WHITE, width=round(12 * ZOOM * s), joint="curve")
    d.polygon(outline, fill=INK)
    return img.resize((size, size), Image.LANCZOS)


def banner(scale, font_path):
    w, h = round(320 * scale), round(180 * scale)
    img = Image.new("RGB", (w * OVER, h * OVER), BACKGROUND)
    tile = round(75 * scale)
    x0 = round(20 * scale)
    tile_img = logo_tile(tile * OVER)
    img.paste(tile_img, (x0 * OVER, (h - tile) // 2 * OVER), tile_img)
    d = ImageDraw.Draw(img)
    # The name fills the room right of the tile, its capitals at most half the tile's height.
    left = (x0 + tile + round(18 * scale)) * OVER
    room = w * OVER - left - round(20 * scale) * OVER
    size = round(tile * 0.55 * OVER)
    while True:
        font = ImageFont.truetype(font_path, size)
        track = 0.1 * size
        width = sum(font.getlength(c) for c in "CINEMATICA") + track * 9
        if width <= room or size < 8:
            break
        size -= 1
    top, bottom = font.getbbox("C")[1], font.getbbox("C")[3]
    y = (h * OVER - (bottom - top)) / 2 - top
    x = left
    for c in "CINEMATICA":
        d.text((x, y), c, font=font, fill=TEXT)
        x += font.getlength(c) + track
    return img.resize((w, h), Image.LANCZOS)


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    for density, scale in SIZES.items():
        out = os.path.join(RES, "drawable-%s" % density, "banner.png")
        banner(scale, sys.argv[1]).save(out, optimize=True)
        print("wrote", os.path.relpath(out))


if __name__ == "__main__":
    main()
