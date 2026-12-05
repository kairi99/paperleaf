# SPDX-License-Identifier: GPL-3.0-or-later
"""Write photos for the import tests: page_1.jpg, page_2.jpg (generated pages), and exif_rotated.jpg (page 0 stored sideways, 480x640,
with EXIF orientation 6, so it shows upright as 640x480). Usage: python tools/make_import_fixtures.py OUTDIR  (run from web/; needs pillow, numpy)"""
import sys
from pathlib import Path
from PIL import Image
from make_pages import page

out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
for i in (1, 2):
    page(i)[0].save(out / f"page_{i}.jpg", quality=92)
exif = Image.Exif(); exif[0x0112] = 6
page(0)[0].rotate(90, expand=True).save(out / "exif_rotated.jpg", quality=92, exif=exif)
