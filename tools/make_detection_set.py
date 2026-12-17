# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate the page-detection evaluation set: synthetic scenes, ground-truth corners and model masks.

Usage (needs numpy, opencv-python-headless, onnxruntime: see tools/requirements.txt):
  .venv/bin/python -I tools/make_detection_set.py [--out build/detection-set] [--seed N] [--no-model] [--per-group N]
Writes OUT/<scene>.jpg (the frame, JPEG q95), OUT/<scene>.json (group, size, truth corners) and OUT/<scene>.mask.png
(the 256x256 model probability, 8 bit). Scenes are named p640_<group>_NNN (640x480) and p2000_<group>_NNN (2000x1500).

Ground truth: 4 corners clockwise from the top-left, in source pixels, with pixel edges as the origin (pixel j covers
[j, j+1), the convention of the app's normalised quad). For `edge` scenes the page polygon is clipped to the frame.
The model is fed like the app does: whole frame squashed to 256x256 (bilinear, no antialias), (x - 127.5) / 127.5.
Same seed + same numpy/opencv = identical files. Everything is drawn here: no photos, no fonts, no external data.
"""
import argparse
import json
import math
from pathlib import Path

import cv2
import numpy as np

GROUPS = ["plain", "lowcontrast", "clutter", "shadow", "ruled", "edge", "tilt", "curl"]
SIZES = {"p640": (640, 480), "p2000": (2000, 1500)}
COUNTS = {"p640": 38, "p2000": 20}  # 8 groups: 304 small and 160 large scenes
DEFAULT_SEED = 20261210
DEFAULT_MODEL = "web/public/models/fairscan-segmentation-model.onnx"
CANVAS = (1000, 1414)  # page drawing size (w, h), about A4


def draw_page(rng, kind, strong, paper):
    """Return a BGR page image (CANVAS size). kind: plain, ruled, text, table."""
    w, h = CANVAS
    tint = rng.integers(-4, 5, 3)
    page = np.full((h, w, 3), paper, np.int16) + tint
    page = np.clip(page, 0, 255).astype(np.uint8)
    ink = (40, 40, 40) if not strong else (15, 15, 15)
    if kind == "ruled":
        col = (20, 20, 20) if strong else (190, 150, 90)
        gap = int(rng.integers(36, 52))
        for y in range(120, h - 60, gap):
            cv2.line(page, (30, y), (w - 30, y), col, 3 if strong else 2, cv2.LINE_AA)
        cv2.line(page, (130, 0), (130, h), (60, 60, 220), 3, cv2.LINE_AA)
    elif kind == "text":
        for y in range(110, h - 90, 44):
            x = 90
            while x < w - 160:
                n = int(rng.integers(2, 9))
                width = n * 17
                if x + width > w - 90:
                    break
                cv2.putText(page, "".join(chr(int(c)) for c in rng.integers(97, 123, n)), (x, y),
                            cv2.FONT_HERSHEY_SIMPLEX, 1.0, ink, 2, cv2.LINE_AA)
                x += width + 28
    elif kind == "table":
        cols, rows = int(rng.integers(3, 6)), int(rng.integers(8, 16))
        x0, y0, x1, y1 = 70, 110, w - 70, h - 110
        t = 4 if strong else 2
        for i in range(cols + 1):
            x = x0 + (x1 - x0) * i // cols
            cv2.line(page, (x, y0), (x, y1), ink, t, cv2.LINE_AA)
        for j in range(rows + 1):
            y = y0 + (y1 - y0) * j // rows
            cv2.line(page, (x0, y), (x1, y), ink, t, cv2.LINE_AA)
        for j in range(rows):
            for i in range(cols):
                if rng.random() < 0.6:
                    cx = x0 + (x1 - x0) * i // cols + 14
                    cy = y0 + (y1 - y0) * (j + 1) // rows - 14
                    cv2.putText(page, "".join(chr(int(c)) for c in rng.integers(97, 123, 3)), (cx, cy),
                                cv2.FONT_HERSHEY_SIMPLEX, 0.7, ink, 2, cv2.LINE_AA)
    if strong:  # a printed frame just inside the paper edge, the nastiest inner line
        m = int(rng.integers(24, 50))
        cv2.rectangle(page, (m, m), (w - m, h - m), (20, 20, 20), 4, cv2.LINE_AA)
    return page


def background(rng, shape, group, paper):
    h, w = shape
    if group == "lowcontrast":
        v = paper - rng.uniform(6, 14)  # only 6-14 grey levels darker than the paper
        base = np.array([v, v + rng.integers(-2, 3), v + rng.integers(-2, 3)])
    else:
        base = rng.integers(40, 170, 3)
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    ang = rng.uniform(0, 2 * math.pi)
    grad = (xx * math.cos(ang) + yy * math.sin(ang)) / max(w, h)
    img = base[None, None, :] + grad[..., None] * rng.uniform(-18, 18, 3)[None, None, :] * (0.15 if group == "lowcontrast" else 1)
    img = np.clip(img, 0, 255).astype(np.uint8)
    if group == "clutter":
        s = w / 640
        for _ in range(int(rng.integers(25, 45))):
            c = tuple(int(v) for v in rng.integers(0, 256, 3))
            p = (int(rng.integers(0, w)), int(rng.integers(0, h)))
            r = int(rng.integers(8, 70) * s)
            t = rng.integers(0, 3)
            if t == 0:
                cv2.rectangle(img, p, (p[0] + r * 2, p[1] + r), c, -1 if rng.random() < .6 else int(3 * s))
            elif t == 1:
                cv2.circle(img, p, r, c, -1 if rng.random() < .6 else int(3 * s), cv2.LINE_AA)
            else:
                cv2.line(img, p, (p[0] + int(rng.integers(-200, 200) * s), p[1] + int(rng.integers(-200, 200) * s)), c,
                         int(rng.integers(2, 9) * s), cv2.LINE_AA)
        # bright, paper-like distractors (not under the page: the page is composited over them)
        for _ in range(int(rng.integers(2, 5))):
            p = (int(rng.integers(0, w)), int(rng.integers(0, h)))
            v = int(rng.integers(215, 250))
            cv2.rectangle(img, p, (p[0] + int(rng.integers(40, 160) * s), p[1] + int(rng.integers(30, 120) * s)), (v, v, v), -1)
    noise = rng.normal(0, 4 if group != "clutter" else 8, img.shape)
    return np.clip(img + noise, 0, 255).astype(np.uint8)


def rect_quad(rng, W, H, group):
    """Clockwise quad (TL, TR, BR, BL) of a page seen from a random pose, not clipped."""
    aspect = float(rng.choice([1.414, 1.414, 1.29, 0.707, 1.0]))  # page height / width (portrait mostly)
    hh = rng.uniform(0.5, 0.82) * H
    ww = hh / aspect
    if ww > 0.9 * W:
        ww = 0.9 * W
        hh = ww * aspect
    if group == "tilt":
        pitch, yaw = rng.uniform(30, 55) * rng.choice([-1, 1]), rng.uniform(-25, 25)
    else:
        pitch, yaw = rng.uniform(-14, 14), rng.uniform(-14, 14)
    roll = rng.uniform(-22, 22)
    f = 1.2 * max(W, H)
    pts = np.array([[-ww / 2, -hh / 2, 0], [ww / 2, -hh / 2, 0], [ww / 2, hh / 2, 0], [-ww / 2, hh / 2, 0]])
    a, b, c = (math.radians(v) for v in (pitch, yaw, roll))
    rx = np.array([[1, 0, 0], [0, math.cos(a), -math.sin(a)], [0, math.sin(a), math.cos(a)]])
    ry = np.array([[math.cos(b), 0, math.sin(b)], [0, 1, 0], [-math.sin(b), 0, math.cos(b)]])
    rz = np.array([[math.cos(c), -math.sin(c), 0], [math.sin(c), math.cos(c), 0], [0, 0, 1]])
    p = pts @ (rz @ ry @ rx).T
    z = f * 1.6 + p[:, 2]
    xy = np.stack([p[:, 0] * f * 1.6 / z, p[:, 1] * f * 1.6 / z], 1)
    xy += [W / 2 + rng.uniform(-0.12, 0.12) * W, H / 2 + rng.uniform(-0.1, 0.1) * H]
    return xy


def clockwise(pts):
    c = np.mean(pts, 0)
    order = np.argsort([math.atan2(y - c[1], x - c[0]) for x, y in pts])  # same rule as createQuad
    return np.asarray(pts)[order]


def clip_to_frame(poly, W, H):
    """Sutherland-Hodgman against [0,W]x[0,H]; returns the clipped polygon without repeated vertices."""
    out = [tuple(p) for p in poly]
    for axis, lim, keep_less in ((0, 0, False), (0, W, True), (1, 0, False), (1, H, True)):
        inp, out = out, []
        inside = lambda p: (p[axis] <= lim + 1e-9) if keep_less else (p[axis] >= lim - 1e-9)
        for i, cur in enumerate(inp):
            prev = inp[i - 1]
            if inside(cur) != inside(prev):
                t = (lim - prev[axis]) / (cur[axis] - prev[axis])
                out.append((prev[0] + t * (cur[0] - prev[0]), prev[1] + t * (cur[1] - prev[1])))
            if inside(cur):
                out.append(cur)
    dedup = []
    for p in out:
        if not dedup or math.hypot(p[0] - dedup[-1][0], p[1] - dedup[-1][1]) > 0.5:
            dedup.append(p)
    if len(dedup) > 1 and math.hypot(dedup[0][0] - dedup[-1][0], dedup[0][1] - dedup[-1][1]) <= 0.5:
        dedup.pop()
    return dedup


def pick_quad(rng, W, H, group):
    """Returns (page quad used to draw, truth quad). Rejection sampling keeps scenes inside the rules."""
    for _ in range(500):
        q = rect_quad(rng, W, H, group)
        if group == "edge":
            # push the page against / over one side: touching exactly, or two corners outside it
            axis = int(rng.integers(0, 2))
            sign = int(rng.choice([-1, 1]))
            lim = (W, H)[axis]
            extreme = q[:, axis].max() if sign > 0 else q[:, axis].min()
            target = lim if sign > 0 else 0
            shift = target - extreme + sign * float(rng.choice([0.0, 0.0, 1.0, 1.0, 1.0])) * rng.uniform(0.01, 0.1) * lim
            q = q.copy()
            q[:, axis] += shift
            truth = clip_to_frame(clockwise(q), W, H)
            if len(truth) != 4:
                continue
            truth = clockwise(np.array(truth))
            area = cv2.contourArea(truth.astype(np.float32))
            if area < 0.15 * W * H:
                continue
            return clockwise(q), truth
        m = 0.015
        if q[:, 0].min() < m * W or q[:, 0].max() > (1 - m) * W or q[:, 1].min() < m * H or q[:, 1].max() > (1 - m) * H:
            continue
        if cv2.contourArea(q.astype(np.float32)) < 0.12 * W * H:
            continue
        q = clockwise(q)
        return q, q
    raise RuntimeError(f"no valid quad for {group}")


def render(rng, group, W, H):
    quad, truth = pick_quad(rng, W, H, group)
    kind = str(rng.choice(["plain", "ruled", "text", "table"]))
    if group == "ruled":
        kind = str(rng.choice(["ruled", "table"]))
    paper = int(rng.integers(236, 252))
    page = draw_page(rng, kind, group == "ruled", paper)
    # shrink the page canvas to about its size in the frame, so text is not aliased by the warp
    pw = int(max(np.linalg.norm(quad[1] - quad[0]), np.linalg.norm(quad[2] - quad[3])))
    ph = int(max(np.linalg.norm(quad[3] - quad[0]), np.linalg.norm(quad[2] - quad[1])))
    pw, ph = max(pw, 8), max(ph, 8)
    page = cv2.resize(page, (pw, ph), interpolation=cv2.INTER_AREA)
    src = np.float32([[0, 0], [pw, 0], [pw, ph], [0, ph]])
    dst = (quad - 0.5).astype(np.float32)  # edge convention -> cv2 pixel-centre convention
    M = cv2.getPerspectiveTransform(src - 0.5, dst)
    warped = cv2.warpPerspective(page, M, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)
    # page outline (a curl bows the sides) drawn with sub-pixel precision and antialiasing
    outline = quad
    if group == "curl":
        outline = []
        for i in range(4):
            a, b = quad[i], quad[(i + 1) % 4]
            n = np.array([b[1] - a[1], -(b[0] - a[0])])
            n /= np.linalg.norm(n)
            bow = float(rng.uniform(-1, 1)) * 0.02 * np.linalg.norm(b - a)  # up to 2% of the side
            for t in np.linspace(0, 1, 24, endpoint=False):
                outline.append(a + t * (b - a) + n * bow * math.sin(math.pi * t))
        outline = np.array(outline)
    mask = np.zeros((H, W), np.uint8)
    cv2.fillPoly(mask, [np.round((outline - 0.5) * 16).astype(np.int32)], 255, cv2.LINE_AA, shift=4)
    alpha = (mask.astype(np.float32) / 255)[..., None]
    img = background(rng, (H, W), group, paper) * (1 - alpha) + warped * alpha
    if group == "shadow":
        side = int(rng.integers(0, 4))
        a, b = quad[side], quad[(side + 1) % 4]
        d = (b - a) / np.linalg.norm(b - a)
        n = np.array([d[1], -d[0]])  # outward normal (clockwise polygon, y down)
        if np.dot(n, np.mean(quad, 0) - a) > 0:
            n = -n
        s = W / 640
        offset = rng.uniform(-6, 30) * s  # shadow edge this far inside the paper edge
        ang = math.radians(rng.uniform(-7, 7))
        n2 = np.array([n[0] * math.cos(ang) - n[1] * math.sin(ang), n[0] * math.sin(ang) + n[1] * math.cos(ang)])
        yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
        dist = (xx - (a[0] - n[0] * offset)) * n2[0] + (yy - (a[1] - n[1] * offset)) * n2[1]
        soft = rng.uniform(5, 14) * s
        depth = rng.uniform(0.35, 0.6)
        img = img * (1 - depth / (1 + np.exp(-dist / soft)))[..., None]
    img = cv2.GaussianBlur(img.astype(np.float32), (0, 0), 0.6 * W / 640)
    img = img + rng.normal(0, 2.0, img.shape)
    return np.clip(img, 0, 255).astype(np.uint8), truth, kind


def scene_seed(seed, res, group, i):
    return [seed, list(SIZES).index(res), GROUPS.index(group), i]


def make_scene(seed, res, group, i):
    W, H = SIZES[res]
    rng = np.random.default_rng(scene_seed(seed, res, group, i))
    img, truth, kind = render(rng, group, W, H)
    meta = {"group": group, "res": res, "width": W, "height": H, "content": kind, "seed": seed, "index": i,
            "truth": [round(float(v), 3) for v in np.asarray(truth).reshape(-1)]}
    return img, meta


def count(res, group, per_group):
    return per_group or COUNTS[res]


def run_model(out, model_path):
    import onnxruntime as ort
    sess = ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])
    name = sess.get_inputs()[0].name
    for f in sorted(out.glob("*.jpg")):
        rgb = cv2.cvtColor(cv2.imread(str(f)), cv2.COLOR_BGR2RGB)
        # the app: whole frame squashed to 256x256, bilinear without antialias, (x - 127.5) / 127.5
        x = (cv2.resize(rgb, (256, 256), interpolation=cv2.INTER_LINEAR).astype(np.float32) - 127.5) / 127.5
        p = np.clip(sess.run(None, {name: x[None]})[0][0, :, :, 0], 0, 1)
        cv2.imwrite(str(f.with_suffix(".mask.png")), np.round(p * 255).astype(np.uint8))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="build/detection-set")
    ap.add_argument("--seed", type=int, default=DEFAULT_SEED)
    ap.add_argument("--model", default=DEFAULT_MODEL)
    ap.add_argument("--no-model", action="store_true", help="only write scenes and truth")
    ap.add_argument("--per-group", type=int, default=0, help="scenes per group and size (default 38 / 20)")
    a = ap.parse_args()
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    n = 0
    for res in SIZES:
        for group in GROUPS:
            for i in range(count(res, group, a.per_group)):
                img, meta = make_scene(a.seed, res, group, i)
                name = f"{res}_{group}_{i:03d}"
                cv2.imwrite(str(out / f"{name}.jpg"), img, [cv2.IMWRITE_JPEG_QUALITY, 95])
                (out / f"{name}.json").write_text(json.dumps(meta))
                n += 1
    if not a.no_model:
        run_model(out, a.model)
    print(f"wrote {n} scenes to {out}")


if __name__ == "__main__":
    main()
