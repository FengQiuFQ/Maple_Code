#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Render the Maple Code wordmark banners.

The composition is the MapleSU family look: a heavy grotesque wordmark filled with
a maple-autumn horizontal gradient, microprinted with a ribbon of product words,
and the maple leaf mark to the right of the word. Tokens (palettes, body/bloom
alphas, microprint row metrics, leaf geometry) mirror
MapleSU/tools/brand/render_brand_banners.py, so both marks sit together.

Differences from the MapleSU renderer:
  * Roboto is used through its variable font, instanced at wght 900 with
    FreeType's own outline variation, so no static weight files are needed.
  * Glyph advances come from Pillow/FreeType instead of a hand-rolled GPOS reader.

Outputs are transparent PNGs in the dark and the light palette at the family
size (1800x520) and at the README header size (1032x300).
"""

from __future__ import annotations

import argparse
import math
from dataclasses import dataclass
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

WORD = "Maple Code"

# ── Tokens ─────────────────────────────────────────────────────────────────────

STILL_TIME_SECONDS = 3.4

LEAF_SIZE_RATIO = 0.4
LEAF_GAP_RATIO = 0.05
LEAF_SWAY_SECONDS = 5.2
LEAF_TILT_DEGREES = 19.5
LEAF_SWAY_DEGREES = 4.0
LEAF_BOB = 1.2
LEAF_UNITS = 96.0

BLOOM_RADIUS = 12.0

TRACKING_EM = 0.02

MICRO_ROW = 3.7
MICRO_TEXT = 3.35
MICRO_ROW_SHIFT = 37.3

# The ribbon repeats along each microprint row. Product vocabulary, no credits.
CREDIT_RIBBON = (
    "Maple Code · Terminal · Agent · Diff · Commit · Build · Test · Patch · "
    "Shell · Debug · Refactor · Review · Branch · Merge · "
)

SUPERSAMPLE = 4


def rgb(value: int) -> tuple[int, int, int]:
    return (value >> 16) & 0xFF, (value >> 8) & 0xFF, value & 0xFF


@dataclass(frozen=True)
class MaplePalette:
    stops: tuple[int, ...]
    body_alpha: float
    bloom_alpha: float


MAPLE = {
    True: MaplePalette((0xEAC26C, 0xFFB05C, 0xF58B55, 0xD95343), 0.28, 0.34),
    False: MaplePalette((0xA8650F, 0xBC5A1E, 0xB23F27, 0x962A28), 0.58, 0.12),
}


def clamp(value: float, low: float, high: float) -> float:
    return low if value < low else high if value > high else value


# ── Fonts (variable Roboto instanced through FreeType) ─────────────────────────


class Face:
    def __init__(self, path: Path, weight: int | None = None):
        self.path = path
        self.weight = weight
        self._cache: dict[float, ImageFont.FreeTypeFont] = {}

    def at(self, size: float) -> ImageFont.FreeTypeFont:
        key = max(round(size * 4) / 4, 1.0)
        font = self._cache.get(key)
        if font is None:
            font = ImageFont.truetype(str(self.path), key)
            if self.weight is not None:
                font.set_variation_by_axes([self.weight, 100])
            self._cache[key] = font
        return font

    def advance(self, char: str, size: float) -> float:
        return self.at(size).getlength(char)

    def ink(self, char: str, size: float) -> tuple[float, float, float, float] | None:
        return self.at(size).getbbox(char, anchor="ls")

    def ascent(self, size: float) -> float:
        return self.at(size).getmetrics()[0]


@dataclass
class Fonts:
    heavy: Face
    medium: Face
    mono: Face


# ── Text layout ────────────────────────────────────────────────────────────────


class TextRun:
    """Per-glyph pen positions plus tight ink bounds, letter-spaced like the app."""

    def __init__(self, text: str, face: Face, size: float, tracking_em: float = 0.0):
        self.text = text
        self.face = face
        self.size = size
        spacing = tracking_em * size
        pen = spacing / 2.0
        self.glyphs: list[tuple[str, float]] = []
        for char in text:
            self.glyphs.append((char, pen))
            pen += face.advance(char, size) + spacing
        self.advance = pen - spacing / 2.0

    def bounds(self) -> tuple[float, float, float, float]:
        left = top = math.inf
        right = bottom = -math.inf
        for char, x in self.glyphs:
            if char.isspace():
                continue
            box = self.face.ink(char, self.size)
            if box is None:
                continue
            left = min(left, x + box[0])
            top = min(top, box[1])
            right = max(right, x + box[2])
            bottom = max(bottom, box[3])
        return left, top, right, bottom

    def draw(self, draw: ImageDraw.ImageDraw, x: float, y: float, scale: float,
             fill=255, embolden: float = 0.0):
        for char, gx in self.glyphs:
            if char.isspace():
                continue
            kwargs = {}
            if embolden > 0:
                kwargs = {"stroke_width": max(1, round(embolden * scale)), "stroke_fill": fill}
            draw.text(((x + gx) * scale, y * scale), char,
                      font=self.face.at(self.size * scale), fill=fill, anchor="ls", **kwargs)


@dataclass
class PlacedWord:
    run: TextRun
    x: float
    y: float
    bounds: tuple[float, float, float, float]

    @property
    def right(self) -> float:
        return self.x + self.bounds[2]

    @property
    def top(self) -> float:
        return self.y + self.bounds[1]


def place_word(text: str, face: Face, fit_width: float, fit_height: float,
               box_width: float, box_height: float) -> PlacedWord:
    run = TextRun(text, face, fit_height, TRACKING_EM)
    left, top, right, bottom = run.bounds()
    size = fit_height * min(fit_width / (right - left), fit_height / (bottom - top))
    run = TextRun(text, face, size, TRACKING_EM)
    left, top, right, bottom = run.bounds()
    return PlacedWord(
        run=run,
        x=(box_width - (right - left)) / 2.0 - left,
        y=(box_height - (bottom - top)) / 2.0 - top,
        bounds=(left, top, right, bottom),
    )


def word_mask(word: PlacedWord, width: int, height: int) -> Image.Image:
    mask = Image.new("L", (width * SUPERSAMPLE, height * SUPERSAMPLE), 0)
    word.run.draw(ImageDraw.Draw(mask), word.x, word.y, SUPERSAMPLE)
    return mask


def downsample(image: Image.Image, width: int, height: int) -> Image.Image:
    return image.resize((width, height), Image.Resampling.BOX)


# ── Glow, gradients ────────────────────────────────────────────────────────────


def blur_sigma(radius_px: float) -> float:
    return 0.57735 * radius_px + 0.5 if radius_px > 0 else 0.0


def glow_layer(mask: Image.Image, color_layer: Image.Image, radius_px: float, opacity: float) -> Image.Image:
    blurred = mask.filter(ImageFilter.GaussianBlur(blur_sigma(radius_px)))
    alpha = blurred.point(lambda v: round(v * opacity))
    layer = color_layer.copy()
    layer.putalpha(alpha)
    return layer


def solid(width: int, height: int, color: int) -> Image.Image:
    return Image.new("RGB", (width, height), rgb(color))


def horizontal_gradient(width: int, height: int, stops: tuple[int, ...]) -> Image.Image:
    row = Image.new("RGB", (width, 1))
    pixels = row.load()
    segments = len(stops) - 1
    colors = [rgb(c) for c in stops]
    for x in range(width):
        t = clamp((x + 0.5) / width, 0.0, 1.0) * segments
        i = min(int(t), segments - 1)
        f = t - i
        a, b = colors[i], colors[i + 1]
        pixels[x, 0] = tuple(round(a[k] + (b[k] - a[k]) * f) for k in range(3))
    return row.resize((width, height), Image.Resampling.NEAREST)


# ── Maple leaf ─────────────────────────────────────────────────────────────────


def leaf_points(cx: float, cy: float, size: float, degrees: float) -> list[tuple[float, float]]:
    outline = [
        (48, 7), (57, 28), (64, 22), (62, 43), (79, 31), (78, 43), (91, 44), (75, 60),
        (80, 66), (56, 70), (52, 78), (47, 78), (42, 70), (17, 66), (22, 60),
        (6, 44), (20, 43), (18, 31), (35, 43), (33, 22), (40, 28),
    ]
    return [leaf_transform(u, v, cx, cy, size, degrees) for u, v in outline]


def leaf_transform(u, v, cx, cy, size, degrees):
    k = size / LEAF_UNITS
    x, y = (u - LEAF_UNITS / 2) * k, (v - LEAF_UNITS / 2) * k
    a = math.radians(degrees)
    return cx + x * math.cos(a) - y * math.sin(a), cy + x * math.sin(a) + y * math.cos(a)


def draw_leaf(width: int, height: int, cx: float, cy: float, size: float, degrees: float,
              start: int, end: int) -> Image.Image:
    """Outline filled with a linear gradient, plus the stem, both antialiased."""
    s = SUPERSAMPLE
    mask = Image.new("L", (width * s, height * s), 0)
    draw = ImageDraw.Draw(mask)
    draw.polygon([(x * s, y * s) for x, y in leaf_points(cx, cy, size, degrees)], fill=255)
    stroke = 2.6 * size / LEAF_UNITS * s
    p0 = leaf_transform(48, 70, cx, cy, size, degrees)
    p1 = leaf_transform(49, 92, cx, cy, size, degrees)
    draw.line([(p0[0] * s, p0[1] * s), (p1[0] * s, p1[1] * s)], fill=255, width=max(1, round(stroke)))
    for px, py in (p0, p1):
        r = stroke / 2
        draw.ellipse((px * s - r, py * s - r, px * s + r, py * s + r), fill=255)
    alpha = downsample(mask, width, height)

    g0 = leaf_transform(20, 8, cx, cy, size, degrees)
    g1 = leaf_transform(72, 84, cx, cy, size, degrees)
    dx, dy = g1[0] - g0[0], g1[1] - g0[1]
    length2 = dx * dx + dy * dy
    a, b = rgb(start), rgb(end)
    color = Image.new("RGB", (width, height))
    bbox = alpha.getbbox() or (0, 0, 0, 0)
    pixels = color.load()
    for y in range(bbox[1], bbox[3]):
        for x in range(bbox[0], bbox[2]):
            t = clamp(((x + 0.5 - g0[0]) * dx + (y + 0.5 - g0[1]) * dy) / length2, 0.0, 1.0)
            pixels[x, y] = tuple(round(a[k] + (b[k] - a[k]) * t) for k in range(3))
    color.putalpha(alpha)
    return color


# ── Wordmark ───────────────────────────────────────────────────────────────────


def microprint_mask(width: int, height: int, px_per_dp: float, fonts: Fonts) -> Image.Image:
    size = MICRO_TEXT * px_per_dp
    run = TextRun(CREDIT_RIBBON, fonts.mono, size)
    ribbon = run.advance
    row_height = MICRO_ROW * px_per_dp
    row_shift = MICRO_ROW_SHIFT * px_per_dp
    # Droid Sans Mono ships only 400; the reference sheet fakes a 600 weight.
    ratio = 1 / 24 + (1 / 32 - 1 / 24) * clamp((size - 9) / 27, 0.0, 1.0)
    embolden = size * ratio / 2
    s = SUPERSAMPLE
    sheet = Image.new("L", (width * s, height * s), 0)
    draw = ImageDraw.Draw(sheet)
    baseline = fonts.mono.ascent(size)
    row = 0
    while baseline - size < height:
        x = -((row * row_shift) % ribbon)
        while x < width:
            run.draw(draw, x, baseline, s, embolden=embolden)
            x += ribbon
        row += 1
        baseline += row_height
    return sheet


def maple_banner(width: int, height: int, px_per_dp: float, dark: bool, soft: bool,
                 fonts: Fonts, time: float = STILL_TIME_SECONDS) -> Image.Image:
    palette = MAPLE[dark]
    w, h = float(width), float(height)
    leaf_size = h * LEAF_SIZE_RATIO
    leaf_gap = h * LEAF_GAP_RATIO
    leaf_ink = leaf_size * 0.72
    word = place_word(WORD, fonts.heavy, w * 0.9 - leaf_ink - leaf_gap, h * 0.88,
                      w - leaf_ink - leaf_gap, h)
    gradient = horizontal_gradient(width, height, palette.stops)

    glyphs = word_mask(word, width, height)
    micro = microprint_mask(width, height, px_per_dp, fonts)
    over = ImageChops.multiply(micro, glyphs)
    body = glyphs.point(lambda v: round(v * palette.body_alpha))
    alpha_ss = ImageChops.add(over, ImageChops.multiply(body, ImageChops.invert(over)))
    word_layer = gradient.copy()
    word_layer.putalpha(downsample(alpha_ss, width, height))

    out = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    if soft:
        mask = downsample(glyphs, width, height)
        out = Image.alpha_composite(out, glow_layer(mask, gradient, BLOOM_RADIUS * px_per_dp,
                                                    palette.bloom_alpha))
    out = Image.alpha_composite(out, word_layer)

    sway = math.sin(2 * math.pi * time / LEAF_SWAY_SECONDS)
    leaf_x = word.right + leaf_gap + leaf_size * 0.3
    leaf_y = word.top + leaf_size * 0.46 + LEAF_BOB * px_per_dp * sway
    leaf = draw_leaf(width, height, leaf_x, leaf_y, leaf_size,
                     LEAF_TILT_DEGREES + LEAF_SWAY_DEGREES * sway,
                     palette.stops[1], palette.stops[3])
    return Image.alpha_composite(out, leaf)


# ── Entry point ────────────────────────────────────────────────────────────────


def load_fonts(directory: Path) -> Fonts:
    def face(name: str, weight: int | None = None) -> Face:
        path = directory / name
        if not path.exists():
            raise SystemExit(f"missing font: {path}")
        return Face(path, weight)

    return Fonts(
        heavy=face("Roboto-VF.ttf", 900),
        medium=face("Roboto-VF.ttf", 500),
        mono=face("DroidSansMono.ttf"),
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--fonts", type=Path, required=True, help="directory with Roboto-VF.ttf and DroidSansMono.ttf")
    parser.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[1] / "assets",
                        help="output directory")
    args = parser.parse_args()

    fonts = load_fonts(args.fonts)
    args.out.mkdir(parents=True, exist_ok=True)

    def emit(name: str, image: Image.Image) -> None:
        path = args.out / f"{name}.png"
        image.save(path, optimize=True)
        print(f"{path}  {image.width}x{image.height}")

    for dark in (True, False):
        theme = "dark" if dark else "light"
        emit(f"maplecode-{theme}", maple_banner(1800, 520, 5.0, dark, True, fonts))
        emit(f"banner-{theme}", maple_banner(1032, 300, 2.87, dark, True, fonts))


if __name__ == "__main__":
    main()
