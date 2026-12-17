# SPDX-License-Identifier: GPL-3.0-or-later
"""Run: .venv/bin/python -I tools/test_make_detection_set.py   (the generator must be repeatable for a seed)."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import numpy as np
import make_detection_set as g


class GeneratorTest(unittest.TestCase):
    def test_same_seed_same_scene(self):
        for group in g.GROUPS:
            a, ma = g.make_scene(7, "p640", group, 3)
            b, mb = g.make_scene(7, "p640", group, 3)
            self.assertTrue(np.array_equal(a, b), group)
            self.assertEqual(ma, mb)

    def test_other_seed_differs(self):
        a, _ = g.make_scene(7, "p640", "plain", 0)
        b, _ = g.make_scene(8, "p640", "plain", 0)
        self.assertFalse(np.array_equal(a, b))

    def test_truth_is_four_corners_inside_the_frame(self):
        for group in g.GROUPS:
            for i in range(10):
                _, m = g.make_scene(1, "p640", group, i)
                t = np.array(m["truth"]).reshape(4, 2)
                self.assertTrue((t >= -1e-6).all() and (t[:, 0] <= 640 + 1e-6).all() and (t[:, 1] <= 480 + 1e-6).all(), group)


if __name__ == "__main__":
    unittest.main()
