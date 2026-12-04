# SPDX-License-Identifier: GPL-3.0-or-later
"""Run TFLite and ONNX on the generated pages; print the lowest mask IoU (threshold 0.5).
Usage: python -I tools/compare_onnx.py PAGES_DIR TFLITE ONNX   (needs ai-edge-litert, onnxruntime, numpy, pillow)"""
import sys
from pathlib import Path
import numpy as np
from PIL import Image
from ai_edge_litert.interpreter import Interpreter
import onnxruntime as ort

pages, tfl, onx = sys.argv[1:4]
it = Interpreter(model_path=tfl); it.allocate_tensors()
i_in, i_out = it.get_input_details()[0], it.get_output_details()[0]
sess = ort.InferenceSession(onx, providers=["CPUExecutionProvider"])
name = sess.get_inputs()[0].name
worst = 1.0
files = sorted(Path(pages).glob("*.jpg"))
for f in files:
    x = (np.asarray(Image.open(f).convert("RGB").resize((256, 256), Image.BILINEAR), np.float32) - 127.5) / 127.5
    x = x[None]
    it.set_tensor(i_in["index"], x); it.invoke()
    a = np.clip(it.get_tensor(i_out["index"]), 0, 1) >= 0.5
    b = np.clip(sess.run(None, {name: x})[0], 0, 1) >= 0.5
    assert a.sum() > 5000, f"empty mask on {f}"  # guards against a vacuous pass
    union = (a | b).sum()
    worst = min(worst, (a & b).sum() / union if union else 1.0)
print(f"pages={len(files)} min_iou={worst:.5f}")
