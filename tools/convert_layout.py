# SPDX-License-Identifier: GPL-3.0-or-later
"""Convert the pinned PP-DocLayout-S ONNX model to a float32 LiteRT file (PC only, never in the app).

Run with the converter environment (see tools/requirements-convert.txt):
  .venv/convert/bin/python -I tools/convert_layout.py --out NEWFOLDER

The ONNX graph is cut before its NonMaxSuppression/TopK tail (LiteRT has no built-in NMS). The .tflite gives:
  image         [1,480,480,3] float32, NHWC (ONNX was NCHW), RGB, /255, then (x-mean)/std
  scale_factor  [1,2] float32 = [480/page_height, 480/page_width]
  boxes  (p2o.pd_op.divide.0.0)  [1,4789,4]  x1,y1,x2,y2 in page pixels
  scores (p2o.pd_op.concat.4.0)  [1,23,4789] per-class scores
The rest must be done outside the model: see nms_rows in tools/compare_layout.py (the reference).
"""
import argparse
import hashlib
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ONNX = ROOT / "bench-assets/layout/pp_doclayout_s.onnx"
ONNX_SHA256 = "33688dbee1c23e34b81777e97cb428eb40f24b242c02b5f623484959e830aec8"
OUTPUTS = ["p2o.pd_op.divide.0.0", "p2o.pd_op.concat.4.0"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True, help="new folder; receives pp-doclayout-s.tflite")
    out = Path(ap.parse_args().out)
    data = ONNX.read_bytes()
    if hashlib.sha256(data).hexdigest() != ONNX_SHA256:
        sys.exit(f"{ONNX} is not the pinned model (download it as described in NOTICE)")
    out.mkdir(parents=True)
    import onnx
    from onnx.utils import extract_model
    with tempfile.TemporaryDirectory() as tmp:
        cut = Path(tmp) / "cut.onnx"
        extract_model(str(ONNX), str(cut), ["image", "scale_factor"], OUTPUTS)
        onnx.checker.check_model(str(cut))
        # -b 1: fixed batch; -osd: no saved_model. onnx2tf must find onnxsim on PATH, so add this Python's bin folder.
        env = {"PATH": f"{Path(sys.executable).parent}:/usr/bin:/bin", "HOME": tmp, "TMPDIR": tmp}
        subprocess.run([str(Path(sys.executable).parent / "onnx2tf"), "-i", str(cut), "-o", str(Path(tmp) / "o"),
                        "-b", "1", "-osd"], check=True, env=env)
        shutil.copy(Path(tmp) / "o/cut_float32.tflite", out / "pp-doclayout-s.tflite")
    print(hashlib.sha256((out / "pp-doclayout-s.tflite").read_bytes()).hexdigest(), out / "pp-doclayout-s.tflite")


if __name__ == "__main__":
    main()
