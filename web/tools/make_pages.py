# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate fictional test photos: a paper sheet with lines of text on a desk, seen at an angle.
Usage: python -I tools/make_pages.py OUTDIR [N]   Writes OUTDIR/page_NN.jpg (640x480). Seeded, so repeatable."""
import random, sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

W, H = 640, 480

def coeffs(src, dst):  # perspective coefficients mapping dst points back to src points
    import numpy as np
    A = []
    for (x, y), (u, v) in zip(dst, src):
        A += [[x, y, 1, 0, 0, 0, -u * x, -u * y], [0, 0, 0, x, y, 1, -v * x, -v * y]]
    b = [c for p in src for c in p]
    return list(np.linalg.solve(np.array(A, float), np.array(b, float)))

def page(seed):
    r = random.Random(seed)
    bg = tuple(r.randint(60, 140) for _ in range(3))
    img = Image.new("RGB", (W, H), bg)
    sheet = Image.new("RGB", (420, 594), (r.randint(235, 252),) * 3)
    d = ImageDraw.Draw(sheet)
    f = ImageFont.load_default(size=16)
    for i in range(24):
        d.text((30, 30 + i * 22), " ".join(r.choice(["alpha", "beta", "gamma", "delta", "lorem", "ipsum", "scan", "leaf"]) for _ in range(6)), fill=(40, 40, 40), font=f)
    s = r.uniform(0.55, 0.8)
    cx, cy = W / 2 + r.uniform(-30, 30), H / 2 + r.uniform(-20, 20)
    w, h = 420 * s * 0.8, 594 * s * 0.8
    j = lambda: r.uniform(-25, 25)
    dst = [(cx - w / 2 + j(), cy - h / 2 + j()), (cx + w / 2 + j(), cy - h / 2 + j()), (cx + w / 2 + j(), cy + h / 2 + j()), (cx - w / 2 + j(), cy + h / 2 + j())]
    src = [(0, 0), (420, 0), (420, 594), (0, 594)]
    warped = sheet.transform((W, H), Image.PERSPECTIVE, coeffs(src, dst), Image.BILINEAR)
    mask = Image.new("L", (W, H), 0)
    ImageDraw.Draw(mask).polygon(dst, fill=255)
    img.paste(warped, (0, 0), mask)
    return img.filter(ImageFilter.GaussianBlur(0.6)), dst  # dst: the sheet's 4 corners in pixels (TL, TR, BR, BL)

if __name__ == "__main__":
    out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
    for i in range(int(sys.argv[2]) if len(sys.argv) > 2 else 20):
        page(i)[0].save(out / f"page_{i:02d}.jpg", quality=92)
