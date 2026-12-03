# SPDX-License-Identifier: GPL-3.0-or-later
"""Word layout evaluation: how well does PP-DocLayout-S find pictures (kept as images) and leave text (kept editable)?

Test tool only, never in the app. Needs the packages in tools/requirements.txt for everything except the scoring
functions, which use only the standard library (numpy, OpenCV, Pillow and ONNX Runtime are loaded inside the
functions that use them).

  eval_layout.py straighten --pages DIR --out NEWDIR     photo + corners -> straightened PNG (no model, JSON untouched)
  eval_layout.py tune --pages DIR --out NEWDIR --freeze  write the settings, rule and hashes before the tuning run
  eval_layout.py tune --pages DIR --out NEWDIR --run     the one tuning run on the generated pages
  eval_layout.py --pages DIR --results NEWFILE           final test on real photos; uses only RESIZE and MIN_SCORE below

Boxes are (x1, y1, x2, y2) in pixels of the straightened page. Areas are exact (fractions), nothing is rounded before
a limit is compared.
"""
import argparse
import hashlib
import json
import math
import sys
import time
from fractions import Fraction
from pathlib import Path

# Chosen with the tuning pages (see tune). None until then; the final test stops while they are None.
RESIZE = "cubic"   # "cubic" (OpenCV INTER_CUBIC) or "linear" (INTER_LINEAR)
MIN_SCORE = 0.4

PICTURE_CLASSES = frozenset({1, 16, 18, 20, 21})        # image, seal, chart, header_image, footer_image
REMOVED_CLASSES = PICTURE_CLASSES | {7, 8}               # plus formula and table
NUM_CLASSES = 23
SIZE = 480
MEAN, STD = (0.485, 0.456, 0.406), (0.229, 0.224, 0.225)
SETTINGS = [(r, m) for r in ("cubic", "linear") for m in (0.3, 0.4, 0.5)]
MODEL_PATH = Path(__file__).resolve().parents[1] / "bench-assets/layout/pp_doclayout_s.onnx"
MODEL_BYTES = 4917852
MODEL_SHA256 = "33688dbee1c23e34b81777e97cb428eb40f24b242c02b5f623484959e830aec8"
# Targets for real photos (plan step 5)
TARGET_FOUND, TARGET_KEPT, TARGET_LOST = Fraction(4, 5), Fraction(9, 10), Fraction(1, 20)
# Straightening limits: photo size is checked before decoding, page size before warping
PHOTO_MAX_PIXELS = 50_000_000
PAGE_MIN_SIDE, PAGE_MAX_SIDE = 300, 6000
PACKAGES = ("numpy", "opencv-python-headless", "onnxruntime", "pillow", "flatbuffers", "packaging", "protobuf")
RULE = ("1. if any setting meets all three targets, choose only among those, otherwise among all six; "
        "2. most pictures found; 3. lowest lost-word fraction (unavailable is worst); 4. highest minimum score; 5. bicubic")


# ---------------------------------------------------------------- boxes and scoring (standard library only)

def _num(v, what):
    if isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(v):
        raise ValueError(f"{what}: not a finite number: {v!r}")
    return v


def check_box(box, what="box"):
    """Return the box as a tuple; ValueError unless it is four finite numbers with x1 < x2 and y1 < y2."""
    if not isinstance(box, (tuple, list)) or len(box) != 4:
        raise ValueError(f"{what}: need four numbers, got {box!r}")
    x1, y1, x2, y2 = (_num(v, what) for v in box)
    if not (x1 < x2 and y1 < y2):
        raise ValueError(f"{what}: reversed or empty box {tuple(box)!r}")
    return (x1, y1, x2, y2)


def parse_detections(rows, count, min_score):
    """Region list [(class_id, score, box)] from the model's rows. Only the first `count` rows are looked at;
    scores equal to min_score are kept. ValueError for a bad count or a broken row."""
    _num(min_score, "min_score")
    if isinstance(count, bool) or not isinstance(count, int) or not 0 <= count <= len(rows):
        raise ValueError(f"count {count!r} is not a whole number from 0 to {len(rows)}")
    out = []
    for i, row in enumerate(rows[:count]):
        if not isinstance(row, (tuple, list)) or len(row) != 6:
            raise ValueError(f"row {i}: need 6 values, got {row!r}")
        cls, score, x1, y1, x2, y2 = (_num(v, f"row {i}") for v in row)
        if cls != int(cls) or not 0 <= cls < NUM_CLASSES:
            raise ValueError(f"row {i}: class id {cls!r} is not a whole number from 0 to {NUM_CLASSES - 1}")
        if x2 < x1 or y2 < y1:
            raise ValueError(f"row {i}: reversed box {row[2:]!r}")
        if score >= min_score:
            out.append((int(cls), score, (x1, y1, x2, y2)))
    return out


def clip_regions(regions, width, height):
    """Cut boxes to the image; boxes left without area are dropped. Returns (regions, number dropped)."""
    kept = []
    for cls, score, (x1, y1, x2, y2) in regions:
        box = (max(x1, 0), max(y1, 0), min(x2, width), min(y2, height))
        if box[0] < box[2] and box[1] < box[3]:
            kept.append((cls, score, box))
    return kept, len(regions) - len(kept)


def _fbox(box, what):
    return tuple(Fraction(v) for v in check_box(box, what))


def _area(b):
    return (b[2] - b[0]) * (b[3] - b[1])


def _inter(a, b):
    w = min(a[2], b[2]) - max(a[0], b[0])
    h = min(a[3], b[3]) - max(a[1], b[1])
    return w * h if w > 0 and h > 0 else Fraction(0)


def _union_area(boxes):
    """Exact area covered by the boxes (coordinate compression; overlaps count once)."""
    xs = sorted({b[0] for b in boxes} | {b[2] for b in boxes})
    total = Fraction(0)
    for x0, x1 in zip(xs, xs[1:]):
        end, covered = None, Fraction(0)
        for y1, y2 in sorted((b[1], b[3]) for b in boxes if b[0] <= x0 and b[2] >= x1):
            if end is None or y1 > end:
                covered += y2 - y1
                end = y2
            elif y2 > end:
                covered += y2 - end
                end = y2
        total += (x1 - x0) * covered
    return total


def picture_scores_exact(truth_boxes, predicted_boxes):
    """(found, total, kept fractions of the found pictures in truth order), all exact."""
    truth = [_fbox(b, "truth picture") for b in truth_boxes]
    pred = [_fbox(b, "predicted picture") for b in predicted_boxes]
    pairs = []
    for i, t in enumerate(truth):
        for j, p in enumerate(pred):
            inter = _inter(t, p)
            if inter:
                iou = inter / (_area(t) + _area(p) - inter)
                if iou >= Fraction(1, 2):
                    pairs.append((-iou, i, j, inter))
    pairs.sort()  # highest IoU first, then lowest truth index, then lowest prediction index
    kept, used = {}, set()
    for _, i, j, inter in pairs:
        if i not in kept and j not in used:
            kept[i] = inter / _area(truth[i])
            used.add(j)
    return len(kept), len(truth), [kept[i] for i in sorted(kept)]


def picture_scores(truth_boxes, predicted_boxes):
    found, total, kept = picture_scores_exact(truth_boxes, predicted_boxes)
    return found, total, [float(k) for k in kept]


def lost_words_exact(text_boxes, removed_boxes, protected_boxes):
    removed = [_fbox(b, "removed box") for b in removed_boxes]
    protected = [_fbox(b, "protected box") for b in protected_boxes]
    lost = Fraction(0)
    for box, words in text_boxes:
        t = _fbox(box, "text box")
        if isinstance(words, bool) or not isinstance(words, int) or words < 0:
            raise ValueError(f"word count must be a whole number, 0 or more: {words!r}")

        def inside(boxes):
            cut = [(max(b[0], t[0]), max(b[1], t[1]), min(b[2], t[2]), min(b[3], t[3])) for b in boxes]
            return [c for c in cut if c[0] < c[2] and c[1] < c[3]]
        r, p = inside(removed), inside(protected)
        # removed and not protected = |removed or protected| - |protected|
        lost += words * (_union_area(r + p) - _union_area(p)) / _area(t)
    return lost


def lost_words(text_boxes, removed_boxes, protected_boxes):
    return float(lost_words_exact(text_boxes, removed_boxes, protected_boxes))


def score_page(page, regions):
    """Exact scores of one page. `page` is the truth JSON; `regions` are the model's regions clipped to the page."""
    pictures = page["pictures"]
    found, total, kept = picture_scores_exact(pictures, [b for c, _, b in regions if c in PICTURE_CLASSES])
    text = [(t["box"], t["words"]) for t in page["text"]]
    lost = lost_words_exact(text, [b for c, _, b in regions if c in REMOVED_CLASSES], list(pictures) + list(page["tables"]))
    return dict(found=found, total=total, kept=kept, lost=lost, words=sum(w for _, w in text))


def group_totals(pages):
    """Totals over pages: sums, never averages of page percentages. None means not available."""
    found, total = sum(p["found"] for p in pages), sum(p["total"] for p in pages)
    kept = [k for p in pages for k in p["kept"]]
    lost, words = sum((p["lost"] for p in pages), Fraction(0)), sum(p["words"] for p in pages)
    return dict(found=found, total=total, picture_recall=Fraction(found, total) if total else None,
                min_kept=min(kept) if kept else None, lost=lost, words=words,
                lost_fraction=lost / words if words else None)


def meets_targets(t):
    """Targets for one group of pages; a total that is not available does not meet its target."""
    return {"found": t["picture_recall"] is not None and t["picture_recall"] >= TARGET_FOUND,
            "kept": t["min_kept"] is not None and t["min_kept"] >= TARGET_KEPT,
            "lost": t["lost_fraction"] is not None and t["lost_fraction"] <= TARGET_LOST}


def choose_steps(results):
    """The choosing rule applied in order; returns [(rule, remaining settings)]. Each result is
    {resize, min_score, totals}."""
    if not results:
        raise ValueError("no results to choose from")
    passing = [r for r in results if all(meets_targets(r["totals"]).values())]
    steps = [("1 meets all three targets (otherwise all six)", passing or list(results))]
    cands = steps[-1][1]
    best = max(r["totals"]["found"] for r in cands)
    cands = [r for r in cands if r["totals"]["found"] == best]
    steps.append(("2 most pictures found", cands))
    lost = lambda r: (1, 0) if r["totals"]["lost_fraction"] is None else (0, r["totals"]["lost_fraction"])
    best = min(lost(r) for r in cands)
    cands = [r for r in cands if lost(r) == best]
    steps.append(("3 lowest lost-word fraction", cands))
    best = max(r["min_score"] for r in cands)
    cands = [r for r in cands if r["min_score"] == best]
    steps.append(("4 highest minimum score", cands))
    cands = [r for r in cands if r["resize"] == "cubic"] or cands
    steps.append(("5 bicubic", cands))
    return steps


def choose_setting(results):
    return choose_steps(results)[-1][1][0]


# ---------------------------------------------------------------- page files

def check_page_json(data, width, height, require_corners):
    """ValueError unless `data` is exactly the page JSON format with boxes inside width x height (None: not checked).
    require_corners: True = corners needed, False = corners must be null, None = either."""
    if not isinstance(data, dict) or set(data) != {"corners", "pictures", "tables", "text"}:
        raise ValueError("page JSON needs exactly: corners, pictures, tables, text")
    c = data["corners"]
    if c is None:
        if require_corners:
            raise ValueError("corners are null; real pages need the four corners")
    else:
        if require_corners is False:
            raise ValueError("corners must be null for generated pages")
        if not isinstance(c, list) or len(c) != 4 or any(not isinstance(p, list) or len(p) != 2 for p in c):
            raise ValueError("corners must be four [x, y] pairs")
        for p in c:
            for v in p:
                _num(v, "corner")

    def inside(box, what):
        b = check_box(box, what)
        if width is not None and (b[0] < 0 or b[1] < 0 or b[2] > width or b[3] > height):
            raise ValueError(f"{what} {b!r} is outside the {width}x{height} page")
    for key in ("pictures", "tables"):
        if not isinstance(data[key], list):
            raise ValueError(f"{key} must be a list")
        for b in data[key]:
            inside(b, key)
    if not isinstance(data["text"], list):
        raise ValueError("text must be a list")
    for t in data["text"]:
        if not isinstance(t, dict) or set(t) != {"box", "words"}:
            raise ValueError("each text item needs exactly: box, words")
        inside(t["box"], "text box")
        if isinstance(t["words"], bool) or not isinstance(t["words"], int) or t["words"] < 0:
            raise ValueError(f"word count must be a whole number, 0 or more: {t['words']!r}")


def _no_constants(name):
    raise ValueError(f"{name} is not valid JSON")


def list_pages(folder, ext, min_pages, min_pictures, require_corners=True):
    """[(stem, page JSON)] of a folder that holds exactly NN.<ext> + NN.json pairs. ValueError for anything else."""
    folder = Path(folder)
    if not folder.is_dir():
        raise ValueError(f"{folder} is not a folder")
    names = {p.name for p in folder.iterdir()}
    stems = sorted({n.split(".")[0] for n in names})
    want = {f"{s}.{e}" for s in stems for e in (ext, "json")}
    if names != want or any(not (len(s) == 2 and s.isdigit()) for s in stems):
        raise ValueError(f"{folder} must hold only NN.{ext} and NN.json pairs; "
                         f"unexpected or missing: {sorted(names ^ want)}")
    pages = []
    for s in stems:
        try:
            data = json.loads((folder / f"{s}.json").read_text(encoding="utf-8"), parse_constant=_no_constants)
            check_page_json(data, None, None, require_corners)
        except ValueError as e:
            raise ValueError(f"{s}.json: {e}") from None
        pages.append((s, data))
    pictures = sum(len(d["pictures"]) for _, d in pages)
    if len(pages) < min_pages or pictures < min_pictures:
        raise ValueError(f"need at least {min_pages} pages and {min_pictures} pictures, found {len(pages)} and {pictures}")
    return pages


def new_folder(path):
    path = Path(path)
    if path.exists() and (not path.is_dir() or any(path.iterdir())):
        raise ValueError(f"{path} exists and is not an empty folder")
    return path


# ---------------------------------------------------------------- straightening (numpy, OpenCV, Pillow)

def load_photo(path):
    """RGB array of a photo with its EXIF rotation applied. Refused before decoding if it is too big."""
    from PIL import Image, ImageOps
    import numpy as np
    try:
        with Image.open(path) as im:
            if im.width * im.height > PHOTO_MAX_PIXELS:
                raise ValueError(f"{path}: {im.width}x{im.height} is more than {PHOTO_MAX_PIXELS} pixels")
            return np.asarray(ImageOps.exif_transpose(im).convert("RGB"))
    except Image.DecompressionBombError as e:
        raise ValueError(f"{path}: {e}") from None


def _check_corners(corners, width, height):
    if not isinstance(corners, (list, tuple)) or len(corners) != 4:
        raise ValueError("need four corners")
    pts = []
    for c in corners:
        if not isinstance(c, (list, tuple)) or len(c) != 2:
            raise ValueError("each corner needs x and y")
        x, y = (float(_num(v, "corner")) for v in c)
        if not (0 <= x <= width - 1 and 0 <= y <= height - 1):
            raise ValueError(f"corner {(x, y)} is outside the {width}x{height} photo")
        pts.append((x, y))
    cross = [(pts[(i + 1) % 4][0] - pts[i][0]) * (pts[(i + 2) % 4][1] - pts[(i + 1) % 4][1])
             - (pts[(i + 1) % 4][1] - pts[i][1]) * (pts[(i + 2) % 4][0] - pts[(i + 1) % 4][0]) for i in range(4)]
    # clockwise on screen (y points down) and convex: every turn the same way
    if min(cross) <= 0:
        raise ValueError("corners are not a convex shape in the order top-left, top-right, bottom-right, bottom-left")
    tl, tr, br, bl = pts
    if not (tl[0] + tl[1] < br[0] + br[1] and tr[0] - tr[1] > bl[0] - bl[1]):
        raise ValueError("corners do not start at the top-left")
    return pts


def straighten_array(photo, corners):
    """Perspective-correct the page: output size = rounded (half up) mean of opposite edge lengths, bilinear."""
    import cv2
    import numpy as np
    height, width = photo.shape[:2]
    tl, tr, br, bl = pts = _check_corners(corners, width, height)
    w = math.floor((math.dist(tl, tr) + math.dist(bl, br)) / 2 + 0.5)
    h = math.floor((math.dist(tl, bl) + math.dist(tr, br)) / 2 + 0.5)
    if not (PAGE_MIN_SIDE <= w <= PAGE_MAX_SIDE and PAGE_MIN_SIDE <= h <= PAGE_MAX_SIDE):
        raise ValueError(f"page would be {w}x{h}; allowed sides are {PAGE_MIN_SIDE} to {PAGE_MAX_SIDE}")
    m = cv2.getPerspectiveTransform(np.array(pts, np.float32), np.array([(0, 0), (w - 1, 0), (w - 1, h - 1), (0, h - 1)], np.float32))
    return cv2.warpPerspective(photo, m, (w, h), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)


def load_page_image(folder, stem, data, ext):
    """The straightened page for the final test (the same function the straighten command uses)."""
    return straighten_array(load_photo(Path(folder) / f"{stem}.{ext}"), data["corners"])


def cmd_straighten(pages, out):
    from PIL import Image
    listed = list_pages(pages, "jpg", 1, 0, require_corners=True)
    out = new_folder(out)
    done = []
    for stem, data in listed:
        page = load_page_image(pages, stem, data, "jpg")
        check_page_json(data, page.shape[1], page.shape[0], True)
        done.append((stem, page))
    out.mkdir(parents=True, exist_ok=True)
    for stem, page in done:
        Image.fromarray(page).save(out / f"{stem}.png")
        print(f"{stem}: {page.shape[1]}x{page.shape[0]}")
    return 0


# ---------------------------------------------------------------- the model (numpy, OpenCV, ONNX Runtime)

def load_session(path=MODEL_PATH):
    """CPU-only session on the pinned model, built from the hash-checked bytes (so no external data can be read);
    input and output names, types and shapes are checked against what the plan says."""
    import onnxruntime as ort
    data = Path(path).read_bytes()
    if len(data) != MODEL_BYTES or hashlib.sha256(data).hexdigest() != MODEL_SHA256:
        raise ValueError(f"{path} is not the pinned model (download it as described in NOTICE)")
    opts = ort.SessionOptions()
    opts.log_severity_level = 3
    session = ort.InferenceSession(data, opts, providers=["CPUExecutionProvider"])
    ins = {i.name: (i.type, list(i.shape[1:])) for i in session.get_inputs()}
    outs = {o.name: (o.type, list(o.shape)) for o in session.get_outputs()}
    if (ins != {"image": ("tensor(float)", [3, SIZE, SIZE]), "scale_factor": ("tensor(float)", [2])}
            or {k: (v[0], v[1][1:]) for k, v in outs.items() if k == "fetch_name_0"} != {"fetch_name_0": ("tensor(float)", [6])}
            or outs.get("fetch_name_1") != ("tensor(int32)", [1]) or len(outs) != 2
            or session.get_providers() != ["CPUExecutionProvider"]):
        raise ValueError(f"model inputs/outputs differ from the plan: {ins} {outs}")
    return session


def detect_raw(session, page, resize):
    """Model run on an RGB page array. Returns (rows, count) exactly as the model gives them."""
    import cv2
    import numpy as np
    height, width = page.shape[:2]
    interp = {"cubic": cv2.INTER_CUBIC, "linear": cv2.INTER_LINEAR}[resize]
    x = cv2.resize(page, (SIZE, SIZE), interpolation=interp).astype(np.float32) / 255
    x = (x - np.array(MEAN, np.float32)) / np.array(STD, np.float32)
    image = np.ascontiguousarray(x.transpose(2, 0, 1)[None], dtype=np.float32)
    scale = np.array([[SIZE / height, SIZE / width]], dtype=np.float32)
    rows, count = session.run(["fetch_name_0", "fetch_name_1"], {"image": image, "scale_factor": scale})
    return rows.tolist(), int(count.reshape(-1)[0])


def score_setting(pages, raw, min_score):
    """pages: [(name, truth JSON, width, height)]; raw: {name: {"rows", "count"}} -> (per-page results, totals)."""
    per_page, scored = [], []
    for name, data, w, h in pages:
        regions = parse_detections(raw[name]["rows"], raw[name]["count"], min_score)
        regions, dropped = clip_regions(regions, w, h)
        s = score_page(data, regions)
        scored.append(s)
        per_page.append(dict(page=name, dropped=dropped, regions=len(regions), **s))
    return per_page, group_totals(scored)


# ---------------------------------------------------------------- reporting

def _fr(x):
    return None if x is None else {"exact": str(x), "float": float(x)}


def _jsonable(per_page, totals):
    pages = [dict(p, kept=[_fr(k) for k in p["kept"]], lost=_fr(p["lost"])) for p in per_page]
    t = dict(totals, picture_recall=_fr(totals["picture_recall"]), min_kept=_fr(totals["min_kept"]),
             lost=_fr(totals["lost"]), lost_fraction=_fr(totals["lost_fraction"]))
    return pages, dict(t, targets=meets_targets(totals))


def _pct(x):
    return "not available" if x is None else f"{float(x) * 100:.2f}%"


def _print_report(per_page, totals):
    for p in per_page:
        kept = ", ".join(f"{float(k):.4f}" for k in p["kept"]) or "-"
        print(f"page {p['page']}: pictures found {p['found']}/{p['total']}  kept [{kept}]  "
              f"lost words {float(p['lost']):.2f}/{p['words']}  boxes dropped by clipping {p['dropped']}")
    t, ok = totals, meets_targets(totals)
    print(f"pictures found: {t['found']}/{t['total']} = {_pct(t['picture_recall'])}  (target >= 80%)  {'PASS' if ok['found'] else 'FAIL'}")
    print(f"lowest kept fraction of a found picture: {_pct(t['min_kept'])}  (target >= 90%)  {'PASS' if ok['kept'] else 'FAIL'}")
    print(f"words lost: {float(t['lost']):.2f}/{t['words']} = {_pct(t['lost_fraction'])}  (target <= 5%)  {'PASS' if ok['lost'] else 'FAIL'}")
    print("Lost words are an estimate: each text box is assumed to hold its words evenly over its area.")


def _versions():
    from importlib.metadata import version
    return {p: version(p) for p in PACKAGES} | {"python": sys.version.split()[0]}


def _sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


# ---------------------------------------------------------------- commands

def run_final(pages_dir, results_path):
    if RESIZE is None or MIN_SCORE is None:
        raise ValueError("the resize method and minimum score are not chosen yet (tune on the generated pages first)")
    results = Path(results_path)
    if results.exists():
        raise ValueError(f"{results} exists; choose a new results file")
    listed = list_pages(pages_dir, "jpg", 20, 20, require_corners=True)
    session = load_session()
    pages, raw = [], {}
    for stem, data in listed:
        page = load_page_image(pages_dir, stem, data, "jpg")
        h, w = page.shape[:2]
        check_page_json(data, w, h, True)
        pages.append((stem, data, w, h))
        rows, count = detect_raw(session, page, RESIZE)
        raw[stem] = dict(rows=rows, count=count)
    per_page, totals = score_setting(pages, raw, MIN_SCORE)
    _print_report(per_page, totals)
    jp, jt = _jsonable(per_page, totals)
    with open(results, "x", encoding="utf-8") as f:
        json.dump(dict(resize=RESIZE, min_score=MIN_SCORE, model_sha256=MODEL_SHA256, versions=_versions(),
                       raw=raw, pages=jp, totals=jt), f, indent=1)
    print(f"saved {results}")
    return 0


def cmd_tune(pages_dir, out, freeze, run):
    """Freeze (settings, rule, hashes), then one run of all six settings on the generated tuning pages."""
    from PIL import Image
    import numpy as np
    out = Path(out)
    listed = list_pages(pages_dir, "png", 20, 20, require_corners=False)
    files = {"model": _sha256(MODEL_PATH), "eval_layout.py": _sha256(__file__)}
    for stem, _ in listed:
        for ext in ("png", "json"):
            files[f"pages/{stem}.{ext}"] = _sha256(Path(pages_dir) / f"{stem}.{ext}")
    frozen = out / "freeze.json"
    if freeze:
        out = new_folder(out)
        out.mkdir(parents=True, exist_ok=True)
        with open(frozen, "x", encoding="utf-8") as f:
            json.dump(dict(time=time.strftime("%Y-%m-%d %H:%M:%S %z"), settings=[dict(resize=r, min_score=m) for r, m in SETTINGS],
                           rule=RULE, preparation="RGB, cv2.resize to 480x480 (uint8), /255, mean/std, CHW; scale_factor [[480/h, 480/w]]",
                           sha256=files, versions=_versions()), f, indent=1)
        print(f"frozen {len(files)} hashes in {frozen}")
        return 0
    if not frozen.is_file() or json.loads(frozen.read_text())["sha256"] != files:
        raise ValueError("no matching freeze.json: freeze first, and do not change the pages, model or script")
    if (out / "raw.json").exists():
        raise ValueError("the tuning run was already done; it is not repeated")
    progress = open(out / "progress.log", "a", buffering=1)
    session = load_session()
    pages, raw = [], {}
    for resize in ("cubic", "linear"):
        for stem, data in listed:
            page = np.asarray(Image.open(Path(pages_dir) / f"{stem}.png").convert("RGB"))
            h, w = page.shape[:2]
            check_page_json(data, w, h, False)
            if resize == "cubic":
                pages.append((stem, data, w, h))
            rows, count = detect_raw(session, page, resize)
            raw.setdefault(resize, {})[stem] = dict(rows=rows, count=count)
            progress.write(f"{time.strftime('%H:%M:%S')} {resize} {stem} {count} detections\n")
    with open(out / "raw.json", "x", encoding="utf-8") as f:
        json.dump(raw, f)
    results, report = [], []
    for resize, m in SETTINGS:
        per_page, totals = score_setting(pages, raw[resize], m)
        results.append(dict(resize=resize, min_score=m, totals=totals))
        jp, jt = _jsonable(per_page, totals)
        report.append(dict(resize=resize, min_score=m, pages=jp, totals=jt))
        print(f"== {resize} min_score {m}")
        _print_report(per_page, totals)
    steps = choose_steps(results)
    chosen = steps[-1][1][0]
    label = lambda r: f"{r['resize']}/{r['min_score']}"
    with open(out / "results.json", "x", encoding="utf-8") as f:
        json.dump(dict(settings=report, versions=_versions()), f, indent=1)
    with open(out / "choice.json", "x", encoding="utf-8") as f:
        json.dump(dict(chosen=dict(resize=chosen["resize"], min_score=chosen["min_score"]), rule=RULE,
                       steps=[dict(rule=n, remaining=[label(r) for r in c]) for n, c in steps]), f, indent=1)
    for n, c in steps:
        print(f"rule {n}: {[label(r) for r in c]}")
    print(f"chosen: {label(chosen)}")
    return 0


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    try:
        if argv[:1] == ["straighten"]:
            ap = argparse.ArgumentParser(prog="eval_layout.py straighten")
            ap.add_argument("--pages", required=True, help="folder of NN.jpg + NN.json with corners")
            ap.add_argument("--out", required=True, help="new or empty folder for NN.png")
            a = ap.parse_args(argv[1:])
            return cmd_straighten(a.pages, a.out)
        if argv[:1] == ["tune"]:
            ap = argparse.ArgumentParser(prog="eval_layout.py tune")
            ap.add_argument("--pages", required=True)
            ap.add_argument("--out", required=True)
            g = ap.add_mutually_exclusive_group(required=True)
            g.add_argument("--freeze", action="store_true")
            g.add_argument("--run", action="store_true")
            a = ap.parse_args(argv[1:])
            return cmd_tune(a.pages, a.out, a.freeze, a.run)
        ap = argparse.ArgumentParser(description="Final test on real pages with the settings chosen on the tuning pages.")
        ap.add_argument("--pages", required=True, help="folder of NN.jpg + NN.json (with corners)")
        ap.add_argument("--results", required=True, help="new file for the full results")
        a = ap.parse_args(argv)
        return run_final(a.pages, a.results)
    except (ValueError, OSError) as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
