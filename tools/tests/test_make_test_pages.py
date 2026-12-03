# SPDX-License-Identifier: GPL-3.0-or-later
# Needs Pillow: run with .venv/bin/python -I -m unittest discover -s tools/tests -p 'test_make_test_pages.py'
import importlib.util
import tempfile
import unittest
from pathlib import Path

_path = Path(__file__).resolve().parents[1] / "make_test_pages.py"
_spec = importlib.util.spec_from_file_location("make_test_pages", _path)
gen = importlib.util.module_from_spec(_spec)
_lp = importlib.util.spec_from_file_location("layout_pages", Path(__file__).resolve().parents[1] / "layout_pages.py")
lp = importlib.util.module_from_spec(_lp)
try:
    _spec.loader.exec_module(gen)
    _lp.loader.exec_module(lp)
except ModuleNotFoundError as e:  # system Python has only the standard library
    raise unittest.SkipTest(f"needs Pillow (use .venv/bin/python): {e}")


def rec(text, bbox, base, block=0):
    return dict(text=text, family="DejaVu", variant="sans", weight="regular", cap=28, x=bbox[0], base=base,
                bbox=bbox, block=block, size=38)


class MakeTestPagesTest(unittest.TestCase):
    def test_fonts_match_their_pinned_hashes(self):
        gen.check_fonts()

    def test_wrong_font_hash_stops(self):
        key = ("DejaVu", "sans", "regular")
        path, _good, info = gen.FONTS[key]
        gen.FONTS[key] = (path, "0" * 64, info)
        try:
            with self.assertRaises(gen.PageError):
                gen.check_fonts()
        finally:
            gen.FONTS[key] = (path, _good, info)

    def test_overlapping_lines_are_rejected(self):
        with self.assertRaises(gen.PageError):
            gen.check_layout([rec("a", (100, 200, 300, 240), 230), rec("b", (100, 220, 300, 260), 250)])

    def test_line_outside_the_margin_is_rejected(self):
        with self.assertRaises(gen.PageError):
            gen.check_layout([rec("a", (20, 200, 300, 240), 230)])

    def test_missing_glyph_is_detected(self):
        font = gen.font_for("DejaVu", "sans", "regular", 28)[0]
        self.assertEqual(gen.glyph_problems(font, "áéíóúüñ¿¡"), [])
        self.assertEqual(gen.glyph_problems(font, "中"), ["中"])

    def test_refuses_non_empty_output_folder(self):
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "keep.txt").write_text("x")
            with self.assertRaises(gen.PageError):
                gen.generate(d, 1)
            self.assertEqual([p.name for p in Path(d).iterdir()], ["keep.txt"])

    def test_committed_pages_match_generator_output(self):
        # Regenerates all 20 pages and compares bytes with the committed ones (also proves determinism).
        committed = Path(__file__).resolve().parents[2] / "app/src/androidTest/assets/ocr"
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(gen.generate(Path(d) / "out", gen.DEFAULT_SEED), 20)
            files = sorted(p.relative_to(Path(d) / "out") for p in (Path(d) / "out").rglob("*") if p.is_file())
            self.assertEqual(len(files), 40)
            for f in files:
                self.assertEqual((Path(d) / "out" / f).read_bytes(), (committed / f).read_bytes(), str(f))


class LayoutPagesTest(unittest.TestCase):
    def page(self):
        import random
        return lp.Page(gen, lp.s("en"), random.Random(1))

    def block(self, pg, x, y):
        layer, words = pg.text_layer("one two three", pg.font(), 300)
        return pg.put(layer, x, y, "text", words)

    def test_good_page_passes_the_checks(self):
        pg = self.page()
        self.block(pg, 100, 100)
        self.block(pg, 100, 300)
        lp.check_page(pg, "t")

    def test_overlapping_boxes_are_rejected(self):
        pg = self.page()
        self.block(pg, 100, 100)
        self.block(pg, 150, 110)
        with self.assertRaises(lp.PageError):
            lp.check_page(pg, "t")

    def test_box_outside_the_page_is_rejected(self):
        pg = self.page()
        self.block(pg, 100, 100)
        pg.text[0]["box"][2] = lp.W + 5
        with self.assertRaises(lp.PageError):
            lp.check_page(pg, "t")

    def test_box_that_is_not_tight_is_rejected(self):
        pg = self.page()
        self.block(pg, 100, 100)
        pg.text[0]["box"][3] += 15
        with self.assertRaises(lp.PageError):
            lp.check_page(pg, "t")

    def test_drawing_without_a_box_is_rejected(self):
        pg = self.page()
        self.block(pg, 100, 100)
        pg.text.pop()
        with self.assertRaises(lp.PageError):
            lp.check_page(pg, "t")

    def test_bad_word_count_is_rejected(self):
        pg = self.page()
        self.block(pg, 100, 100)
        pg.text[0]["words"] = 2.5
        with self.assertRaises(lp.PageError):
            lp.check_page(pg, "t")

    def test_page_mix(self):
        self.assertEqual(len(lp.PAGES), 20)
        self.assertEqual({st["lang"] for st, _ in lp.PAGES}, {"en", "es"})

    def test_refuses_non_empty_output_folder(self):
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "keep.txt").write_text("x")
            with self.assertRaises(gen.PageError):
                gen.generate_layout(d, 1)
            self.assertEqual([p.name for p in Path(d).iterdir()], ["keep.txt"])

    def test_committed_layout_pages_match_generator_output(self):
        # Regenerates the 20 tuning pages and compares every PNG and JSON byte for byte (also proves determinism).
        committed = Path(__file__).resolve().parents[2] / "app/src/androidTest/assets/layout"
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(gen.generate_layout(Path(d) / "out", gen.DEFAULT_SEED), 20)
            files = sorted(p.relative_to(Path(d) / "out") for p in (Path(d) / "out").rglob("*") if p.is_file())
            self.assertEqual(len(files), 40)
            for f in files:
                self.assertEqual((Path(d) / "out" / f).read_bytes(), (committed / f).read_bytes(), str(f))
            self.assertEqual(sorted(p.relative_to(committed) for p in committed.rglob("*") if p.is_file()), files)


if __name__ == "__main__":
    unittest.main()
