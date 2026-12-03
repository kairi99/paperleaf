# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare the LiteRT layout model with the ONNX original on the generated tuning pages (PC only).

  .venv/convert/bin/python -I tools/compare_layout.py --tflite FILE [--pages DIR] [--min-score 0.4]

Needs numpy, OpenCV, Pillow, onnxruntime and ai-edge-litert (the converter environment). Exit 0 only if all four
targets pass. nms_rows is the reference for what the Kotlin code must do with the model's boxes and scores.
"""
import argparse
import importlib.util
import statistics
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("eval_layout", HERE / "eval_layout.py")
ev = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ev)

LABEL_T, SCORE_T = 0.98, 0.05   # share with the same label, score difference limit


def iou(a, b):
    w, h = min(a[2], b[2]) - max(a[0], b[0]), min(a[3], b[3]) - max(a[1], b[1])
    i = w * h if w > 0 and h > 0 else 0.0
    return i / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i)


def nms_rows(boxes, scores, score_thr=0.025, iou_thr=0.6, per_class=1000, keep=100):
    """What ONNX's tail does. boxes [N][4] x1y1x2y2, scores [C][N]. Per class: keep scores > score_thr, sort by score
    (ties: lower index first), greedily keep a box unless its IoU with a kept one is > iou_thr, at most per_class per
    class. Then the best `keep` of all kept (class, box) pairs by score -> rows [class, score, x1, y1, x2, y2]."""
    kept = []
    for c, sc in enumerate(scores):
        order = sorted((i for i, s in enumerate(sc) if s > score_thr), key=lambda i: (-sc[i], i))
        sel = []
        for i in order:
            if len(sel) >= per_class:
                break
            if all(iou(boxes[i], boxes[j]) <= iou_thr for j in sel):
                sel.append(i)
        kept += [(sc[i], c, i) for i in sel]
    kept.sort(key=lambda t: -t[0])
    return [[c, s, *boxes[i]] for s, c, i in kept[:keep]]


def prepare(page, resize="cubic"):
    """Same input as eval_layout.detect_raw, as NCHW float32 plus scale_factor."""
    import cv2
    import numpy as np
    h, w = page.shape[:2]
    x = cv2.resize(page, (ev.SIZE, ev.SIZE), interpolation=cv2.INTER_CUBIC).astype(np.float32) / 255
    x = (x - np.array(ev.MEAN, np.float32)) / np.array(ev.STD, np.float32)
    return (np.ascontiguousarray(x.transpose(2, 0, 1)[None], dtype=np.float32),
            np.array([[ev.SIZE / h, ev.SIZE / w]], dtype=np.float32))


def main():
    import numpy as np
    from PIL import Image
    from ai_edge_litert.interpreter import Interpreter
    ap = argparse.ArgumentParser()
    ap.add_argument("--tflite", required=True)
    ap.add_argument("--pages", default=str(HERE.parent / "app/src/androidTest/assets/layout/tune"))
    ap.add_argument("--min-score", type=float, default=ev.MIN_SCORE)
    a = ap.parse_args()
    session = ev.load_session()
    it = Interpreter(a.tflite, num_threads=1)
    it.allocate_tensors()
    ins = {d["name"]: d["index"] for d in it.get_input_details()}
    outs = {d["name"]: d["index"] for d in it.get_output_details()}

    def run_tflite(x, sf):
        it.set_tensor(ins["image"], x.transpose(0, 2, 3, 1).copy())
        it.set_tensor(ins["scale_factor"], sf)
        it.invoke()
        return it.get_tensor(outs["p2o.pd_op.divide.0.0"])[0], it.get_tensor(outs["p2o.pd_op.concat.4.0"])[0]

    listed = ev.list_pages(a.pages, "png", 20, 20, require_corners=False)
    pages, raw_o, raw_t, matches, n_onnx = [], {}, {}, [], 0
    for stem, data in listed:
        page = np.asarray(Image.open(Path(a.pages) / f"{stem}.png").convert("RGB"))
        h, w = page.shape[:2]
        pages.append((stem, data, w, h))
        rows, count = ev.detect_raw(session, page, "cubic")
        raw_o[stem] = dict(rows=rows, count=count)
        boxes, scores = run_tflite(*prepare(page))
        trows = nms_rows(boxes.tolist(), scores.tolist())
        raw_t[stem] = dict(rows=trows, count=len(trows))
        o = ev.parse_detections(rows, count, a.min_score)
        t = ev.parse_detections(trows, len(trows), a.min_score)
        for c, s, b in o:
            n_onnx += 1
            # one box can carry two labels (same coordinates), so prefer the same label when its IoU is >= 0.9
            best = max(t, key=lambda r: (iou(b, r[2]) >= 0.9 and r[0] == c, iou(b, r[2])), default=None)
            matches.append((iou(b, best[2]), c == best[0], abs(s - best[1])) if best else (0.0, False, 1.0))
    iou_share = sum(m[0] >= 0.9 for m in matches) / n_onnx
    label_share = sum(m[1] for m in matches) / n_onnx
    max_diff = max(m[2] for m in matches)
    extra = sum(len(ev.parse_detections(r["rows"], r["count"], a.min_score)) for r in raw_t.values()) - n_onnx
    print(f"ONNX boxes at min score {a.min_score}: {n_onnx} (LiteRT+NMS has {extra:+d} more)")
    print(f"IoU >= 0.9: {iou_share:.2%} (target >= 95%)   same label: {label_share:.2%} (>= 98%)   "
          f"max score difference: {max_diff:.4f} (<= 0.05); lowest IoU {min(m[0] for m in matches):.4f}")
    tot = {}
    for name, raw in (("ONNX", raw_o), ("LiteRT", raw_t)):
        _, tot[name] = ev.score_setting(pages, raw, a.min_score)
        print(name, tot[name])
    # Reference metrics within 1 point (fractions)
    o, t = tot["ONNX"], tot["LiteRT"]
    print("Reference metrics, difference in points: " + ", ".join(
        f"{k} {100 * (float(t[k]) - float(o[k])):+.2f}" for k in o if isinstance(o[k], (int, float, ev.Fraction)) and not isinstance(o[k], bool)))
    # speed, 1 thread, median of 20 after 3 warm-ups
    page = np.asarray(Image.open(Path(a.pages) / "01.png").convert("RGB"))
    x, sf = prepare(page)
    for _ in range(3):
        run_tflite(x, sf)
    times = []
    for _ in range(20):
        t0 = time.perf_counter()
        run_tflite(x, sf)
        times.append(time.perf_counter() - t0)
    print(f"LiteRT 1 thread median of 20: {statistics.median(times) * 1000:.0f} ms (model only, no NMS)")
    return 0 if iou_share >= 0.95 and label_share >= LABEL_T and max_diff <= SCORE_T else 1


if __name__ == "__main__":
    sys.exit(main())
