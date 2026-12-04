# SPDX-License-Identifier: GPL-3.0-or-later
"""Write a short Y4M (4:2:0, 640x480, 10 fps, 20 frames) of one generated page, for Chromium's fake camera.
Usage: python tools/make_y4m.py OUT.y4m   (run from web/; needs pillow, numpy)"""
import sys
import numpy as np
from make_pages import page, W, H

page(0)[0].save(sys.argv[1].replace(".y4m", ".jpg"), quality=92)  # same frame for the WebKit init-script camera
img = page(0)[0].convert("YCbCr")
y, cb, cr = (np.asarray(c, dtype=np.uint8) for c in img.split())
sub = lambda c: c.reshape(H // 2, 2, W // 2, 2).mean(axis=(1, 3)).astype(np.uint8)
frame = y.tobytes() + sub(cb).tobytes() + sub(cr).tobytes()
with open(sys.argv[1], "wb") as f:
    f.write(f"YUV4MPEG2 W{W} H{H} F10:1 Ip A1:1 C420jpeg\n".encode())
    for _ in range(20):
        f.write(b"FRAME\n" + frame)
