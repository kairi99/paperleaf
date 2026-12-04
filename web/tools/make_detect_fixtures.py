# SPDX-License-Identifier: GPL-3.0-or-later
"""Write 3 generated pages for tests/detector.test.ts: tests/pages/page_N.rgba.gz (640x480 RGBA, gzip) and tests/pages/corners.json
(each page's corners, relative 0-1, TL TR BR BL). Usage: python tools/make_detect_fixtures.py   (run from web/; needs pillow, numpy)"""
import gzip, json
from pathlib import Path
from make_pages import page, W, H

out = Path("tests/pages"); out.mkdir(parents=True, exist_ok=True)
corners = []
for i in range(3):
    img, dst = page(i)
    (out / f"page_{i}.rgba.gz").write_bytes(gzip.compress(img.convert("RGBA").tobytes(), 9, mtime=0))
    corners.append([[x / W, y / H] for x, y in dst])
(out / "corners.json").write_text(json.dumps(corners))
