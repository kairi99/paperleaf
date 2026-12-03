# SPDX-License-Identifier: GPL-3.0-or-later
# Tests the NMS reference that the Kotlin code must match. Standard library only.
import importlib.util
import unittest
from pathlib import Path

_spec = importlib.util.spec_from_file_location("compare_layout", Path(__file__).resolve().parents[1] / "compare_layout.py")
cl = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cl)


class NmsRowsTest(unittest.TestCase):
    def test_suppresses_overlap_per_class_and_keeps_both_labels(self):
        boxes = [[0, 0, 10, 10], [0, 0, 10, 9], [50, 50, 60, 60]]
        scores = [[0.9, 0.8, 0.0], [0.5, 0.0, 0.0], [0.0, 0.0, 0.03]]  # 3 classes
        rows = cl.nms_rows(boxes, scores)
        self.assertEqual([(r[0], r[1]) for r in rows], [(0, 0.9), (1, 0.5), (2, 0.03)])  # box 1 suppressed in class 0 only

    def test_score_threshold_is_strict_and_keep_limit(self):
        self.assertEqual(cl.nms_rows([[0, 0, 1, 1]], [[0.025]]), [])
        boxes = [[i * 2, 0, i * 2 + 1, 1] for i in range(5)]
        self.assertEqual(len(cl.nms_rows(boxes, [[0.9] * 5], keep=3)), 3)


if __name__ == "__main__":
    unittest.main()
