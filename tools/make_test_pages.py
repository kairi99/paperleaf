# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate the OCR test pages: 1240x1754 grayscale PNGs plus the exact text drawn on them.

Usage (needs Pillow, see tools/requirements.txt):
  .venv/bin/python -I tools/make_test_pages.py --out DIR [--seed N]
Writes DIR/{tune,final}/{eng,spa}/NN.png and NN.txt. Refuses to write into a non-empty folder.
  .venv/bin/python -I tools/make_test_pages.py --mode layout --out DIR [--seed N]
Writes the 20 Word-layout tuning pages DIR/tune/NN.png and NN.json (see tools/layout_pages.py).
Same Pillow + same fonts + same seed = identical files.

Fixed rules (chosen before any OCR run, never tuned afterwards):
  page 1240x1754, margins >= 90 px on every side, ink grey 25-55 on paper grey 238-250,
  capital-H height 24-40 px on every line (checked on the rendered font), line pitch >= 1.35 em,
  lighting: linear gradient of at most 10% darkening; blur: Gaussian radius 0.5-0.9 px;
  noise: uniform +-3 grey levels. No rotation, no JPEG.
Fonts must match the pinned SHA-256 below, otherwise generation stops (no fallback font).
"""
import argparse
import hashlib
import importlib.util
import random
import sys
import types
import unicodedata
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

W, H = 1240, 1754
MARGIN = 90
RIGHT = 110
CAP_MIN, CAP_MAX = 24, 40
MIN_CHARS = 600
PITCH_MIN = 1.35
BLUR = (0.5, 0.9)
LIGHT_MAX = 0.10
NOISE = 3
INK = (25, 55)
PAPER = (238, 250)
ALLOWED = set(chr(c) for c in range(32, 127)) | set("áéíóúüñÁÉÍÓÚÜÑ¿¡€–")
SPANISH_MARKS = "áéíóúüñ¿¡"

_DEJAVU = ("DejaVu", "2.37 (Debian fonts-dejavu-core 2.37-8)", "https://dejavu-fonts.github.io/",
           "Bitstream Vera licence (free redistribution; DejaVu changes public domain)")
_LIBERATION = ("Liberation", "2.1.5 (Debian fonts-liberation 1:2.1.5-3)", "https://github.com/liberationfonts",
               "SIL Open Font License 1.1")
_D, _L = "/usr/share/fonts/truetype/dejavu/", "/usr/share/fonts/truetype/liberation/"
# (family, variant, weight) -> (path, sha256, family info)
FONTS = {
    ("DejaVu", "sans", "regular"): (_D + "DejaVuSans.ttf", "57f73e11f51999432bf7ab22ce55b6f945d5eca1bf824404cfa9ec2e3718c84e", _DEJAVU),
    ("DejaVu", "sans", "bold"): (_D + "DejaVuSans-Bold.ttf", "a4c5bc453ca281d90ea079e596da7ae0dfeb5777497c29ec254e76d97ff6f890", _DEJAVU),
    ("DejaVu", "serif", "regular"): (_D + "DejaVuSerif.ttf", "8cb29f7db250ebb2551a6ce2c1e0bfd5a0eb520e9e233370db0493e82e1f36f7", _DEJAVU),
    ("DejaVu", "serif", "bold"): (_D + "DejaVuSerif-Bold.ttf", "aac3f559445d23f0f567a243f91f3f6ad6cb4b5cafa1521a3479fffe0637f0bd", _DEJAVU),
    ("Liberation", "sans", "regular"): (_L + "LiberationSans-Regular.ttf", "bade59d822652f76e6941aa87b40a87c13d1cc70db98ededb5011127efafd1d3", _LIBERATION),
    ("Liberation", "sans", "bold"): (_L + "LiberationSans-Bold.ttf", "1b5f2da6f4cadce4c05b9ecebe3a6fcd374eb95ae443605e799f4c3287978939", _LIBERATION),
    ("Liberation", "serif", "regular"): (_L + "LiberationSerif-Regular.ttf", "9caef765d2e891c10dd73658894f01e660fe0c1c83e0bda7d6edf561d8f623d4", _LIBERATION),
    ("Liberation", "serif", "bold"): (_L + "LiberationSerif-Bold.ttf", "443a4dbd694b6e4689925947b456e0532e10b19c90fa32eb39ea6c2cd9db9ebd", _LIBERATION),
}
FAMILY = {"tune": "DejaVu", "final": "Liberation"}  # different families for tuning and final pages
DEFAULT_SEED = 20260601


class PageError(Exception):
    pass


def check_fonts():
    for (fam, var, weight), (path, want, _info) in FONTS.items():
        p = Path(path)
        if not p.is_file():
            raise PageError(f"font missing: {path}")
        got = hashlib.sha256(p.read_bytes()).hexdigest()
        if got != want:
            raise PageError(f"font hash mismatch for {path}: expected {want}, got {got}")


_cache = {}


def font_for(family, variant, weight, cap):
    """Font whose rendered capital H is exactly `cap` px high; returns (font, size)."""
    key = (family, variant, weight, cap)
    if key not in _cache:
        path = FONTS[(family, variant, weight)][0]
        for size in range(10, 150):
            f = ImageFont.truetype(path, size, layout_engine=ImageFont.Layout.BASIC)
            b = f.getbbox("H", anchor="ls")
            if b[3] - b[1] == cap:
                break
        else:
            raise PageError(f"no size gives cap height {cap} for {path}")
        _cache[key] = (f, size)
    return _cache[key]


def _glyph(font, ch):
    im = Image.new("L", (150, 150), 0)
    ImageDraw.Draw(im).text((20, 100), ch, fill=255, font=font, anchor="ls")
    return im.tobytes(), im.getbbox()


def glyph_problems(font, text):
    """Characters outside the allowed set, or that the font draws as its missing-glyph box."""
    notdef = _glyph(font, "\U0010FFFE")[0]
    bad = []
    for ch in sorted(set(text) - {" "}):
        data, box = _glyph(font, ch)
        if ch not in ALLOWED or data == notdef or box is None:
            bad.append(ch)
    return bad


def wrap(font, text, width):
    lines, cur = [], ""
    for word in text.split():
        if font.getlength(word) > width:
            raise PageError(f"word too long for the line: {word!r}")
        trial = f"{cur} {word}".strip()
        if font.getlength(trial) <= width:
            cur = trial
        else:
            lines.append(cur)
            cur = word
    return lines + [cur]


def layout(blocks, style, family, rng):
    """Return line records: dict(text, font_key, cap, x, baseline, bbox, block)."""
    left = style["left"]
    y = MARGIN + 20 + rng.randrange(0, 21)
    recs, prev_pitch = [], 0
    for bi, (kind, text) in enumerate(blocks):
        weight = "bold" if kind == "h" else "regular"
        cap = {"h": style["head"], "s": style["small"]}.get(kind, style["body"])
        font, size = font_for(family, style["variant"], weight, cap)
        pitch = round(size * style["gap"])
        indent = 40 if kind == "li" else 0
        lines = wrap(font, text, W - left - RIGHT - indent)
        y += pitch if bi == 0 else round(max(pitch, prev_pitch) * 0.55) + pitch
        for li, line in enumerate(lines):
            x = left + (indent if li else 0)
            b = font.getbbox(line, anchor="ls")
            recs.append(dict(text=line, family=family, variant=style["variant"], weight=weight, cap=cap,
                             x=x, base=y, bbox=(x + b[0], y + b[1], x + b[2], y + b[3]), block=bi, size=size))
            y += pitch if li < len(lines) - 1 else 0
        prev_pitch = pitch
    return recs


def check_layout(recs):
    """Raise PageError if a line leaves the page margins, two lines touch, or the text height is out of range."""
    last = None
    for r in recs:
        l, t, rt, b = r["bbox"]
        if l < MARGIN or t < MARGIN or rt > W - MARGIN or b > H - MARGIN:
            raise PageError(f"line outside margins: {r['text']!r} {r['bbox']}")
        font = font_for(r["family"], r["variant"], r["weight"], r["cap"])[0]
        hb = font.getbbox("H", anchor="ls")
        if not CAP_MIN <= hb[3] - hb[1] <= CAP_MAX:
            raise PageError(f"capital H height {hb[3] - hb[1]} out of range: {r['text']!r}")
        if last is not None:
            if r["base"] <= last["base"] or r["bbox"][1] < last["bbox"][3] + 2:
                raise PageError(f"lines overlap or are out of order: {last['text']!r} / {r['text']!r}")
            if r["base"] - last["base"] < PITCH_MIN * min(r["size"], last["size"]) * 0.97 and r["block"] == last["block"]:
                raise PageError(f"lines too close: {r['text']!r}")
        last = r


def page_text(recs):
    out, prev = [], None
    for r in recs:
        if prev is not None and r["block"] != prev:
            out.append("")
        out.append(unicodedata.normalize("NFC", r["text"]))
        prev = r["block"]
    return "\n".join(out) + "\n"


def render(recs, rng):
    paper = rng.randint(*PAPER)
    ink = rng.randint(*INK)
    img = Image.new("L", (W, H), paper)
    d = ImageDraw.Draw(img)
    for r in recs:
        font = font_for(r["family"], r["variant"], r["weight"], r["cap"])[0]
        d.text((r["x"], r["base"]), r["text"], fill=ink, font=font, anchor="ls")
    # lighting: blend two directional gradients, at most LIGHT_MAX darkening
    base = Image.linear_gradient("L")
    ops = [lambda g: g, lambda g: g.transpose(Image.Transpose.FLIP_TOP_BOTTOM),
           lambda g: g.transpose(Image.Transpose.ROTATE_90), lambda g: g.transpose(Image.Transpose.ROTATE_270)]
    g = Image.blend(rng.choice(ops)(base), rng.choice(ops)(base), 0.5).resize((W, H), Image.Resampling.BILINEAR)
    depth = rng.uniform(0.04, LIGHT_MAX)
    img = ImageChops.multiply(img, g.point(lambda v: round(255 * (1 - depth) + v * depth)))
    img = img.filter(ImageFilter.GaussianBlur(rng.uniform(*BLUR)))
    noise = Image.frombytes("L", (W, H), rng.randbytes(W * H)).point(lambda v: v * 2 * NOISE // 255)
    return ImageChops.add(img, noise, 1.0, -NOISE)


def check_text(lang, recs, text):
    flat = " ".join(text.split())
    if len(flat) < MIN_CHARS:
        raise PageError(f"only {len(flat)} characters")
    if lang == "spa" and [c for c in SPANISH_MARKS if c not in flat]:
        raise PageError(f"Spanish page misses {[c for c in SPANISH_MARKS if c not in flat]}")
    if [ln for ln in text.split("\n") if ln] != [unicodedata.normalize("NFC", r["text"]) for r in recs]:
        raise PageError("text file does not match the drawn lines")
    for r in recs:
        bad = glyph_problems(font_for(r["family"], r["variant"], r["weight"], r["cap"])[0], r["text"])
        if bad:
            raise PageError(f"characters missing in the font: {bad}")


def check_image(img):
    if img.size != (W, H) or img.mode != "L":
        raise PageError("wrong image size or mode")
    hist = img.histogram()
    total = W * H
    median = next(i for i in range(256) if sum(hist[:i + 1]) >= total / 2)
    if median < 200 or min(i for i in range(256) if hist[i]) > 110:
        raise PageError("page is not dark text on light paper")


def load_texts():
    spec = importlib.util.spec_from_file_location("test_page_texts", Path(__file__).resolve().parent / "test_page_texts.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return {"tune": (mod.TUNE, mod.TUNE_STYLE), "final": (mod.FINAL, mod.FINAL_STYLE)}


def generate(out, seed):
    check_fonts()
    out = Path(out)
    if out.exists() and any(out.iterdir()):
        raise PageError(f"{out} is not empty; refusing to overwrite")
    texts = load_texts()
    n = 0
    for split, (pages, styles) in texts.items():
        for lang in ("eng", "spa"):
            assert len(pages[lang]) == 5 and len(styles[lang]) == 5
            for i, (blocks, style) in enumerate(zip(pages[lang], styles[lang]), 1):
                rng = random.Random(f"{seed}/{split}/{lang}/{i}")
                recs = layout(blocks, style, FAMILY[split], rng)
                check_layout(recs)
                text = page_text(recs)
                check_text(lang, recs, text)
                img = render(recs, rng)
                check_image(img)
                d = out / split / lang
                d.mkdir(parents=True, exist_ok=True)
                img.save(d / f"{i:02d}.png", optimize=True)  # lossless, no metadata chunks
                (d / f"{i:02d}.txt").write_text(text, encoding="utf-8", newline="\n")
                n += 1
    return n


def generate_layout(out, seed, only=None):
    spec = importlib.util.spec_from_file_location("layout_pages", Path(__file__).resolve().parent / "layout_pages.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod.generate(types.SimpleNamespace(**globals()), out, seed, only)  # the helpers of this file


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", required=True, help="new or empty output folder")
    ap.add_argument("--seed", type=int, default=DEFAULT_SEED)
    ap.add_argument("--mode", choices=("ocr", "layout"), default="ocr")
    a = ap.parse_args(argv)
    try:
        n = generate(a.out, a.seed) if a.mode == "ocr" else generate_layout(a.out, a.seed)
        print(f"wrote {n} pages to {a.out}")
    except PageError as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
