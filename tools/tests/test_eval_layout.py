# SPDX-License-Identifier: GPL-3.0-or-later
# Scoring tests need only the standard library. Tests that need numpy/OpenCV/Pillow are skipped without them:
#   python3 -I -m unittest discover -s tools/tests -p 'test_eval_layout.py' -v
import contextlib
import importlib.util
import io
import json
import math
import subprocess
import sys
import tempfile
import unittest
from fractions import Fraction
from pathlib import Path

_path = Path(__file__).resolve().parents[1] / "eval_layout.py"
_spec = importlib.util.spec_from_file_location("eval_layout", _path)
ev = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ev)

_missing = [m for m in ("numpy", "cv2", "PIL") if importlib.util.find_spec(m) is None]
NEEDS_IMAGING = unittest.skipIf(bool(_missing), "needs " + ", ".join(_missing) + " (use .venv/bin/python)")


class ScoringTest(unittest.TestCase):  # the six tests from the plan, word for word
    def test_padding_and_low_scores_are_ignored(self):
        rows = [[1, .9, 0, 0, 10, 10], [2, .2, 0, 0, 5, 5], [1, .99, 0, 0, 1, 1]]
        self.assertEqual(ev.parse_detections(rows, 2, .5), [(1, .9, (0, 0, 10, 10))])

    def test_found_picture_and_kept_area(self):
        self.assertEqual(ev.picture_scores([(0, 0, 10, 10), (20, 20, 30, 30)],
                                           [(0, 0, 9, 10)]), (1, 2, [.9]))

    def test_one_box_cannot_match_two_pictures(self):
        found, total, _ = ev.picture_scores([(0, 0, 10, 10), (0, 0, 10, 10)], [(0, 0, 10, 10)])
        self.assertEqual((found, total), (1, 2))

    def test_words_under_removed_area_are_lost(self):
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [(0, 0, 5, 10)], []), 10.0)

    def test_overlapping_removed_areas_count_once(self):
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)],
                                       [(0, 0, 5, 10), (0, 0, 5, 10)], []), 10.0)

    def test_words_inside_real_tables_are_not_counted_as_lost(self):
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [(0, 0, 10, 10)],
                                       [(0, 0, 10, 10)]), 0.0)


class ParseDetectionsTest(unittest.TestCase):
    def test_score_exactly_on_the_minimum_is_kept(self):
        self.assertEqual(ev.parse_detections([[3, .5, 0, 0, 4, 4]], 1, .5), [(3, .5, (0, 0, 4, 4))])
        self.assertEqual(ev.parse_detections([[3, .4999, 0, 0, 4, 4]], 1, .5), [])

    def test_class_ids_become_ints(self):
        (cls, _, _), = ev.parse_detections([[7.0, .9, 0, 0, 4, 4]], 1, .3)
        self.assertIs(type(cls), int)

    def test_count_outside_the_rows_is_rejected(self):
        rows = [[1, .9, 0, 0, 4, 4]]
        for bad in (-1, 2, 1.5, True, "1", None, float("nan")):
            with self.assertRaises(ValueError, msg=repr(bad)):
                ev.parse_detections(rows, bad, .3)
        self.assertEqual(ev.parse_detections(rows, 0, .3), [])

    def test_broken_rows_are_rejected(self):
        good = [1, .9, 0, 0, 4, 4]
        broken = [[1, .9, 0, 0, 4], [1, .9, 0, 0, 4, 4, 5], [float("nan"), .9, 0, 0, 4, 4],
                  [1, float("inf"), 0, 0, 4, 4], [1, .9, 0, 0, float("-inf"), 4], [1.5, .9, 0, 0, 4, 4],
                  [-1, .9, 0, 0, 4, 4], [23, .9, 0, 0, 4, 4], ["1", .9, 0, 0, 4, 4], [1, .9, 5, 0, 4, 4],
                  [1, .9, 0, 5, 4, 4], [True, .9, 0, 0, 4, 4], "abc", None]
        for row in broken:
            with self.assertRaises(ValueError, msg=repr(row)):
                ev.parse_detections([good, row], 2, .3)
        # rows after count are padding and are never looked at
        self.assertEqual(len(ev.parse_detections([good, [float("nan")] * 6], 1, .3)), 1)
        with self.assertRaises(ValueError):
            ev.parse_detections([good], 1, float("nan"))

    def test_clipping_drops_boxes_without_area_and_reports_them(self):
        regions = [(1, .9, (-5, -5, 20, 20)), (1, .9, (120, 0, 130, 10)), (1, .9, (50, 50, 50, 60)), (8, .8, (90, 90, 120, 120))]
        kept, dropped = ev.clip_regions(regions, 100, 100)
        self.assertEqual(kept, [(1, .9, (0, 0, 20, 20)), (8, .8, (90, 90, 100, 100))])
        self.assertEqual(dropped, 2)


class PictureScoresTest(unittest.TestCase):
    def test_iou_of_exactly_half_is_found(self):
        self.assertEqual(ev.picture_scores([(0, 0, 10, 10)], [(0, 0, 10, 5)]), (1, 1, [.5]))
        self.assertEqual(ev.picture_scores([(0, 0, 10, 10)], [(0, 0, 10, 4.9)])[0], 0)

    def test_tie_goes_to_the_lowest_truth_index(self):
        # pred (0,0,6,10) has IoU 2/3 with both pictures; the first one must win (kept 1.0, not 2/3)
        truth = [(0, 0, 4, 10), (0, 0, 9, 10)]
        self.assertEqual(ev.picture_scores(truth, [(0, 0, 6, 10)]), (1, 2, [1.0]))

    def test_result_does_not_depend_on_prediction_order(self):
        truth = [(0, 0, 10, 10), (0, 0, 10, 10)]
        a, b = (0, 0, 8, 10), (0, 0, 6, 10)
        self.assertEqual(ev.picture_scores(truth, [a, b]), (2, 2, [.8, .6]))
        self.assertEqual(ev.picture_scores(truth, [b, a]), (2, 2, [.8, .6]))

    def test_highest_iou_is_matched_first(self):
        truth = [(0, 0, 10, 10), (0, 0, 10, 20)]
        self.assertEqual(ev.picture_scores(truth, [(0, 0, 10, 20)]), (1, 2, [1.0]))

    def test_no_pictures_and_no_predictions(self):
        self.assertEqual(ev.picture_scores([], [(0, 0, 1, 1)]), (0, 0, []))
        self.assertEqual(ev.picture_scores([(0, 0, 1, 1)], []), (0, 1, []))
        self.assertEqual(ev.picture_scores([], []), (0, 0, []))

    def test_bad_truth_boxes_are_rejected(self):
        for bad in [(0, 0, float("nan"), 1), (0, 0, float("inf"), 1), (5, 0, 1, 1), (0, 5, 1, 1), (0, 0, 0, 1), (0, 0, 1, 0), (0, 0, 1)]:
            with self.assertRaises(ValueError, msg=repr(bad)):
                ev.picture_scores([bad], [(0, 0, 1, 1)])


class LostWordsTest(unittest.TestCase):
    def test_partly_overlapping_removed_and_protected_boxes(self):
        # removed covers the whole text box, a table covers its top half: half the words are lost
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [(0, 0, 10, 10)], [(0, 0, 10, 5)]), 10.0)
        # removed boxes overlap each other (union x 0..10) and the table (x 2..8): 4 of 10 columns remain lost
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [(0, 0, 6, 10), (4, 0, 10, 10)], [(2, 0, 8, 10)]), 8.0)

    def test_protected_boxes_that_overlap_each_other_count_once(self):
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [(0, 0, 10, 10)], [(0, 0, 10, 5), (0, 3, 10, 5), (0, 0, 10, 5)]), 10.0)

    def test_boxes_outside_the_text_box_do_not_matter(self):
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [(10, 0, 20, 10), (-5, -5, 0, 20)], []), 0.0)

    def test_several_text_boxes_add_up(self):
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20), ((20, 0, 30, 10), 8)], [(0, 0, 10, 10), (20, 0, 25, 10)], []), 24.0)

    def test_nothing_to_lose(self):
        self.assertEqual(ev.lost_words([], [(0, 0, 1, 1)], []), 0.0)
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 20)], [], []), 0.0)
        self.assertEqual(ev.lost_words([((0, 0, 10, 10), 0)], [(0, 0, 10, 10)], []), 0.0)

    def test_bad_input_is_rejected(self):
        for text in [((0, 0, 10, 10), -1), ((0, 0, 10, 10), 1.5), ((0, 0, 10, 10), True), ((0, 0, 10, 10), None),
                     ((0, 0, 0, 10), 5), ((0, 0, float("nan"), 10), 5), ((5, 0, 1, 10), 5)]:
            with self.assertRaises(ValueError, msg=repr(text)):
                ev.lost_words([text], [(0, 0, 1, 1)], [])
        for box in [(0, 0, float("inf"), 1), (3, 0, 1, 1)]:
            with self.assertRaises(ValueError):
                ev.lost_words([((0, 0, 10, 10), 5)], [box], [])
            with self.assertRaises(ValueError):
                ev.lost_words([((0, 0, 10, 10), 5)], [(0, 0, 1, 1)], [box])


def page(found, total, kept=(), lost=0, words=0):
    return dict(found=found, total=total, kept=[Fraction(k) for k in kept], lost=Fraction(lost), words=words)


class GroupTotalsTest(unittest.TestCase):
    def test_totals_are_sums_not_averages_of_page_percentages(self):
        t = ev.group_totals([page(1, 1, [1], 0, 100), page(1, 3, ["9/10"], 10, 100)])
        self.assertEqual((t["found"], t["total"]), (2, 4))
        self.assertEqual(t["picture_recall"], Fraction(1, 2))
        self.assertEqual(t["min_kept"], Fraction(9, 10))
        self.assertEqual(t["lost_fraction"], Fraction(1, 20))

    def test_no_pictures_or_no_words_is_not_available(self):
        t = ev.group_totals([page(0, 0, [], 0, 0)])
        self.assertIsNone(t["picture_recall"])
        self.assertIsNone(t["min_kept"])
        self.assertIsNone(t["lost_fraction"])
        self.assertEqual(ev.meets_targets(t), {"found": False, "kept": False, "lost": False})

    def test_no_picture_found_means_the_kept_target_fails(self):
        t = ev.group_totals([page(0, 5, [], 0, 100)])
        self.assertIsNone(t["min_kept"])
        self.assertFalse(ev.meets_targets(t)["kept"])
        self.assertEqual(t["picture_recall"], 0)

    def test_targets_pass_exactly_on_the_limit(self):
        t = ev.group_totals([page(4, 5, ["9/10", 1, 1, 1], 5, 100)])
        self.assertEqual(ev.meets_targets(t), {"found": True, "kept": True, "lost": True})

    def test_just_below_the_limits_fails(self):
        t = ev.group_totals([page(79, 100, [Fraction(9, 10) - Fraction(1, 10**9)], Fraction(501, 10), 1000)])
        self.assertEqual(ev.meets_targets(t), {"found": False, "kept": False, "lost": False})

    def test_lowest_kept_fraction_decides(self):
        t = ev.group_totals([page(2, 2, [1, "89/100"], 0, 10), page(1, 1, ["95/100"], 0, 10)])
        self.assertEqual(t["min_kept"], Fraction(89, 100))
        self.assertFalse(ev.meets_targets(t)["kept"])


def setting(resize, min_score, found, lost, kept_ok=True, lost_ok=True):
    # totals made so that meets_targets gives the wanted answer: 10 pictures, 1000 words
    t = ev.group_totals([page(found, 10, [1 if kept_ok else "1/2"] * found, Fraction(lost), 1000)])
    return dict(resize=resize, min_score=min_score, totals=t)


class ChooseSettingTest(unittest.TestCase):
    def test_rule_1_only_settings_that_meet_all_targets(self):
        a = setting("cubic", .3, 10, 0, kept_ok=False)  # most found, but misses a target
        b = setting("linear", .4, 8, 40)
        self.assertEqual(ev.choose_setting([a, b]), b)

    def test_rule_1_without_any_passing_setting_choose_from_all(self):
        a = setting("cubic", .3, 6, 10)
        b = setting("linear", .4, 7, 90)
        self.assertEqual(ev.choose_setting([a, b]), b)  # none passes (found < 80% and too many lost); most found wins

    def test_rule_2_most_pictures_found(self):
        a = setting("cubic", .5, 8, 0)
        b = setting("linear", .3, 9, 40)
        self.assertEqual(ev.choose_setting([a, b]), b)

    def test_rule_3_lowest_lost_fraction(self):
        a = setting("cubic", .5, 9, 20)
        b = setting("linear", .3, 9, 10)
        self.assertEqual(ev.choose_setting([a, b]), b)

    def test_rule_4_highest_minimum_score(self):
        a = setting("cubic", .3, 9, 10)
        b = setting("cubic", .5, 9, 10)
        c = setting("cubic", .4, 9, 10)
        self.assertEqual(ev.choose_setting([a, b, c]), b)

    def test_rule_5_bicubic(self):
        a = setting("linear", .4, 9, 10)
        b = setting("cubic", .4, 9, 10)
        self.assertEqual(ev.choose_setting([a, b]), b)
        self.assertEqual(ev.choose_setting([b, a]), b)

    def test_exact_values_are_compared_without_rounding(self):
        a = setting("cubic", .5, 9, 10)
        b = setting("linear", .5, 9, Fraction(10) - Fraction(1, 10**12))
        self.assertEqual(ev.choose_setting([a, b]), b)

    def test_unavailable_lost_fraction_is_worst(self):
        a = dict(resize="cubic", min_score=.5, totals=ev.group_totals([page(9, 10, [1] * 9, 0, 0)]))
        b = setting("linear", .3, 9, 90)
        self.assertEqual(ev.choose_setting([a, b]), b)

    def test_empty_is_an_error(self):
        with self.assertRaises(ValueError):
            ev.choose_setting([])


def good_page(n_pictures=1, corners=None):
    return {"corners": corners, "pictures": [[10, 10 + 100 * i, 90, 90 + 100 * i] for i in range(n_pictures)],
            "tables": [], "text": [{"box": [100, 10, 200, 50], "words": 7}]}


class PageJsonTest(unittest.TestCase):
    def test_good_page_is_accepted(self):
        ev.check_page_json(good_page(), 400, 400, require_corners=False)

    def test_bad_pages_are_rejected(self):
        def mutate(f):
            p = good_page()
            f(p)
            return p
        bad = [
            mutate(lambda p: p.pop("tables")),
            mutate(lambda p: p.update(extra=1)),
            mutate(lambda p: p["pictures"].append([0, 0, 500, 10])),       # outside the page
            mutate(lambda p: p["pictures"].append([-1, 0, 10, 10])),
            mutate(lambda p: p["pictures"].append([0, 0, 0, 10])),          # no area
            mutate(lambda p: p["pictures"].append([0, 0, float("nan"), 10])),
            mutate(lambda p: p["text"].append({"box": [0, 0, 5, 5], "words": 1.5})),
            mutate(lambda p: p["text"].append({"box": [0, 0, 5, 5], "words": -1})),
            mutate(lambda p: p["text"].append({"box": [0, 0, 5, 5]})),
            mutate(lambda p: p["text"].append({"box": [0, 0, 5, 5], "words": 1, "x": 1})),
            mutate(lambda p: p["tables"].append([0, 0, 5])),
            mutate(lambda p: p.update(corners=[[0, 0]])),
            "x", [],
        ]
        for p in bad:
            with self.assertRaises(ValueError, msg=repr(p)):
                ev.check_page_json(p, 400, 400, require_corners=False)

    def test_final_pages_need_corners(self):
        with self.assertRaises(ValueError):
            ev.check_page_json(good_page(), 400, 400, require_corners=True)
        ev.check_page_json(good_page(corners=[[0, 0], [9, 0], [9, 9], [0, 9]]), 400, 400, require_corners=True)


def write_set(d, n, pictures_each=1, ext="jpg", corners=True):
    for i in range(1, n + 1):
        (Path(d) / f"{i:02d}.{ext}").write_bytes(b"x")
        c = [[0, 0], [9, 0], [9, 9], [0, 9]] if corners else None
        (Path(d) / f"{i:02d}.json").write_text(json.dumps(good_page(pictures_each, c)))


class FinalSetChecksTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = Path(self.tmp.name) / "pages"
        self.d.mkdir()

    def tearDown(self):
        self.tmp.cleanup()

    def test_good_set_lists_its_pages(self):
        write_set(self.d, 20)
        self.assertEqual(len(ev.list_pages(self.d, ext="jpg", min_pages=20, min_pictures=20)), 20)

    def test_problems_are_rejected(self):
        for build in (lambda: write_set(self.d, 19),                          # too few pages
                      lambda: write_set(self.d, 20, pictures_each=0),         # too few pictures
                      lambda: (write_set(self.d, 20), (self.d / "05.json").unlink()),
                      lambda: (write_set(self.d, 20), (self.d / "05.jpg").unlink()),
                      lambda: (write_set(self.d, 20), (self.d / "extra.txt").write_text("x")),
                      lambda: (write_set(self.d, 20), (self.d / "21.json").write_text("{}")),
                      lambda: write_set(self.d, 20, ext="png"),               # wrong image type
                      lambda: write_set(self.d, 20, corners=False),           # generated pages have no corners
                      lambda: (write_set(self.d, 20), (self.d / "03.json").write_text("not json"))):
            for p in self.d.iterdir():
                p.unlink()
            build()
            with self.assertRaises(ValueError):
                ev.list_pages(self.d, ext="jpg", min_pages=20, min_pictures=20)

    def test_final_run_stops_until_the_settings_are_chosen(self):
        write_set(self.d, 20)
        out = Path(self.tmp.name) / "results.json"
        err = io.StringIO()
        saved = (ev.RESIZE, ev.MIN_SCORE)
        ev.RESIZE, ev.MIN_SCORE = None, None  # as before they were chosen
        try:
            with contextlib.redirect_stderr(err):
                code = ev.main(["--pages", str(self.d), "--results", str(out)])
        finally:
            ev.RESIZE, ev.MIN_SCORE = saved
        self.assertEqual(code, 2)
        self.assertIn("not chosen", err.getvalue())
        self.assertFalse(out.exists())

    def test_chosen_settings_are_valid(self):
        self.assertIn(ev.RESIZE, ("cubic", "linear"))
        self.assertIn(ev.MIN_SCORE, (0.3, 0.4, 0.5))

    def test_final_run_has_no_option_to_override_the_settings(self):
        for flag in ("--resize", "--min-score", "--model"):
            with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
                ev.main(["--pages", str(self.d), "--results", "x.json", flag, "1"])

    def test_existing_results_file_stops_the_run(self):
        write_set(self.d, 20)
        out = Path(self.tmp.name) / "results.json"
        out.write_text("keep")
        saved = (ev.RESIZE, ev.MIN_SCORE)
        ev.RESIZE, ev.MIN_SCORE = "cubic", .4
        try:
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                code = ev.main(["--pages", str(self.d), "--results", str(out)])
        finally:
            ev.RESIZE, ev.MIN_SCORE = saved
        self.assertEqual(code, 2)
        self.assertIn("exists", err.getvalue())
        self.assertEqual(out.read_text(), "keep")


class CommittedPagesTest(unittest.TestCase):
    def test_tuning_pages_follow_the_json_format_and_the_plan(self):
        folder = Path(__file__).resolve().parents[2] / "app/src/androidTest/assets/layout/tune"
        pages = ev.list_pages(folder, ext="png", min_pages=20, min_pictures=20, require_corners=False)
        self.assertEqual(len(pages), 20)
        for stem, data in pages:
            ev.check_page_json(data, 1240, 1754, require_corners=False)
            boxes = [b for k in ("pictures", "tables") for b in data[k]] + [t["box"] for t in data["text"]]
            for i, a in enumerate(boxes):
                for b in boxes[i + 1:]:
                    self.assertFalse(min(a[2], b[2]) > max(a[0], b[0]) and min(a[3], b[3]) > max(a[1], b[1]), (stem, a, b))
        with self.assertRaises(ValueError):  # they have no corners, so they cannot be used as the final pages
            ev.list_pages(folder, ext="png", min_pages=20, min_pictures=20, require_corners=True)


class LoadingTest(unittest.TestCase):
    def test_importing_loads_no_extra_packages(self):
        code = ("import importlib.util, sys\n"
                f"s = importlib.util.spec_from_file_location('eval_layout', {str(_path)!r})\n"
                "m = importlib.util.module_from_spec(s); s.loader.exec_module(m)\n"
                "print(sorted(x for x in ('numpy', 'cv2', 'PIL', 'onnxruntime') if x in sys.modules))")
        out = subprocess.run([sys.executable, "-I", "-c", code], capture_output=True, text=True, timeout=60, check=True)
        self.assertEqual(out.stdout.strip(), "[]")


@NEEDS_IMAGING
class StraightenTest(unittest.TestCase):
    def setUp(self):
        import numpy
        from PIL import Image
        self.np, self.Image = numpy, Image
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def photo(self, w=1000, h=800):
        """Generated photo: pixel value follows x and y so any shift or flip is visible."""
        x = self.np.linspace(0, 255, w, dtype="float32")[None, :].repeat(h, 0)
        y = self.np.linspace(0, 255, h, dtype="float32")[:, None].repeat(w, 1)
        return self.np.stack([x, y, (x + y) / 2], axis=2).astype("uint8")

    def test_size_is_the_average_of_opposite_edges_rounded_half_up(self):
        a = self.photo()
        out = ev.straighten_array(a, [[100, 100], [600.4, 100], [600.4, 500], [100, 500]])
        self.assertEqual(out.shape, (400, 500, 3))   # width 500.4 -> 500
        out = ev.straighten_array(a, [[100, 100], [600.5, 100], [600.5, 500], [100, 500]])
        self.assertEqual(out.shape[1], 501)         # 500.5 -> 501
        out = ev.straighten_array(a, [[100, 100], [600, 100], [660, 500], [100, 500]])
        self.assertEqual(out.shape[1], 530)         # (500 + 560) / 2

    def test_known_corners_cut_out_the_right_area(self):
        a = self.photo()
        out = ev.straighten_array(a, [[100, 100], [600, 100], [600, 500], [100, 500]])
        self.assertEqual(out.shape, (400, 500, 3))
        want = a[100:500, 100:601].astype(int)
        crop = self.np.asarray(self.Image.fromarray(want.astype("uint8")).resize((500, 400), self.Image.BILINEAR)).astype(int)
        self.assertLess(abs(out.astype(int) - crop).mean(), 2.0)
        self.assertLess(abs(int(out[0, 0, 0]) - int(a[100, 100, 0])), 2)
        self.assertLess(abs(int(out[-1, -1, 1]) - int(a[500, 600, 1])), 3)

    def test_tilted_page_is_made_straight(self):
        # a 400x320 page drawn tilted by 10 degrees on a generated canvas
        from PIL import ImageDraw
        c, s = math.cos(math.radians(10)), math.sin(math.radians(10))
        pts = [(450 + c * x - s * y, 350 + s * x + c * y) for x, y in [(-200, -160), (200, -160), (200, 160), (-200, 160)]]
        im = self.Image.new("RGB", (900, 700), (255, 255, 255))
        ImageDraw.Draw(im).polygon(pts, fill=(200, 30, 30))
        out = ev.straighten_array(self.np.asarray(im), [list(p) for p in pts])
        self.assertEqual(out.shape[:2], (320, 400))
        self.assertGreater((out[10:-10, 10:-10, 0] > 150).mean(), 0.99)
        self.assertGreater((out[10:-10, 10:-10, 1] < 100).mean(), 0.99)

    def test_exif_rotation_is_applied_before_the_corners_are_used(self):
        im = self.Image.fromarray(self.photo(300, 200))       # stored 300 wide, 200 high
        exif = self.Image.Exif()
        exif[0x0112] = 6                                       # shown rotated 90 degrees clockwise
        p = self.dir / "r.jpg"
        im.save(p, quality=95, exif=exif)
        a = ev.load_photo(p)
        self.assertEqual(a.shape[:2], (300, 200))
        # after rotating clockwise, the stored top-left (red 0, green 0) is at the top-right
        self.assertLess(int(a[0, -1, 0]), 20)
        self.assertLess(int(a[0, -1, 1]), 20)
        self.assertGreater(int(a[0, 0, 1]), 200)

    def test_invalid_corners_are_rejected(self):
        a = self.photo()
        ok = [[100, 100], [600, 100], [600, 500], [100, 500]]
        nan, inf = float("nan"), float("inf")
        bad = [None, [], ok[:3], [[1, 2, 3]] * 4, [[nan, 100]] + ok[1:], [[100, inf]] + ok[1:],
               [[-1, 100]] + ok[1:], [[100, 100], [1000, 100], [600, 500], [100, 500]],   # x = W is outside
               [[100, 100], [600, 100], [600, 800], [100, 500]],
               ok[::-1], [ok[1], ok[0], ok[3], ok[2]],                                  # wrong order
               [ok[0], ok[2], ok[1], ok[3]],                                            # bow tie
               [ok[1], ok[2], ok[3], ok[0]],                                            # starts at the wrong corner
               [[100, 100], [600, 100], [600, 500], [500, 150]],                        # not convex
               [[100, 100], [200, 100], [200, 140], [100, 140]],                        # page too small
               [[100, 100], [101, 100], [101, 700], [100, 700]],                        # a thin sliver
               [[True, 100]] + ok[1:], [["1", 100]] + ok[1:]]
        for c in bad:
            with self.assertRaises(ValueError, msg=repr(c)):
                ev.straighten_array(a, c)

    def test_page_larger_than_the_limit_is_rejected(self):
        saved = ev.PAGE_MAX_SIDE
        ev.PAGE_MAX_SIDE = 450
        try:
            with self.assertRaises(ValueError):
                ev.straighten_array(self.photo(), [[100, 100], [600, 100], [600, 500], [100, 500]])
        finally:
            ev.PAGE_MAX_SIDE = saved

    def test_huge_photo_is_refused_before_it_is_decoded(self):
        p = self.dir / "big.png"
        self.Image.new("L", (3000, 2000)).save(p)
        saved = ev.PHOTO_MAX_PIXELS
        ev.PHOTO_MAX_PIXELS = 5_000_000
        try:
            with self.assertRaises(ValueError):
                ev.load_photo(p)
        finally:
            ev.PHOTO_MAX_PIXELS = saved

    def write(self, d, name, corners):
        self.Image.fromarray(self.photo()).save(d / f"{name}.jpg", quality=95)
        (d / f"{name}.json").write_text(json.dumps(
            {"corners": corners, "pictures": [], "tables": [], "text": []}))

    def test_straighten_command_writes_png_to_a_new_folder_and_leaves_the_json_alone(self):
        src = self.dir / "in"
        src.mkdir()
        self.write(src, "01", [[100, 100], [600, 100], [600, 500], [100, 500]])
        before = (src / "01.json").read_bytes()
        out = self.dir / "out"
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(ev.main(["straighten", "--pages", str(src), "--out", str(out)]), 0)
        self.assertEqual([p.name for p in out.iterdir()], ["01.png"])
        self.assertEqual(self.Image.open(out / "01.png").size, (500, 400))
        self.assertEqual((src / "01.json").read_bytes(), before)
        with contextlib.redirect_stderr(io.StringIO()):  # the folder is not empty any more
            self.assertEqual(ev.main(["straighten", "--pages", str(src), "--out", str(out)]), 2)

    def test_straighten_command_rejects_pages_without_corners(self):
        src, out = self.dir / "in", self.dir / "out"
        src.mkdir()
        self.write(src, "01", None)
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(ev.main(["straighten", "--pages", str(src), "--out", str(out)]), 2)
        self.assertFalse(out.exists() and any(out.iterdir()))

    def test_box_check_uses_the_straightened_size(self):
        self.write(self.dir, "01", [[100, 100], [600, 100], [600, 500], [100, 500]])
        a = ev.straighten_array(ev.load_photo(self.dir / "01.jpg"), [[100, 100], [600, 100], [600, 500], [100, 500]])
        h, w = a.shape[:2]
        p = good_page(corners=[[100, 100], [600, 100], [600, 500], [100, 500]])
        p["pictures"] = [[0, 0, w, h]]
        ev.check_page_json(p, w, h, require_corners=True)
        p["pictures"] = [[0, 0, w + 1, h]]
        with self.assertRaises(ValueError):
            ev.check_page_json(p, w, h, require_corners=True)


if __name__ == "__main__":
    unittest.main()
