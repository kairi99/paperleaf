# SPDX-License-Identifier: GPL-3.0-or-later
import importlib.util
import unittest
from pathlib import Path

_path = Path(__file__).resolve().parents[1] / "metrics.py"
_spec = importlib.util.spec_from_file_location("metrics", _path)
metrics = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(metrics)


class MetricsTest(unittest.TestCase):
    def test_exact_text(self):
        self.assertEqual(metrics.character_accuracy("Hello", "Hello"), 1.0)

    def test_one_wrong_character(self):
        self.assertAlmostEqual(metrics.character_accuracy("Hello", "Hallo"), 0.8)

    def test_accents_match_after_normalising(self):
        self.assertEqual(metrics.character_accuracy("café", "café"), 1.0)

    def test_line_breaks_and_spaces_are_collapsed(self):
        self.assertEqual(metrics.character_accuracy("one two", " one\n two "), 1.0)

    def test_empty_result(self):
        self.assertEqual(metrics.character_accuracy("text", ""), 0.0)

    def test_empty_expected_text_is_an_error(self):
        for text in ("", "   \n\t "):
            with self.assertRaises(ValueError):
                metrics.character_accuracy(text, "x")

    def test_longer_result_never_scores_below_zero(self):
        self.assertEqual(metrics.character_accuracy("ab", "abxxxxxxxx"), 0.0)

    def test_page_edits_and_length(self):
        # NFC: the decomposed e + accent counts as one character, so one edit of 4 expected characters.
        self.assertEqual(metrics.page_edits("café", "cafx"), (1, 4))
        self.assertEqual(metrics.page_edits("one two", " one\n two "), (0, 7))
        with self.assertRaises(ValueError):
            metrics.page_edits(" ", "x")

    def test_edit_distance_by_character(self):
        self.assertEqual(metrics.page_edits("abcdef", "badcfe")[0], 4)
        self.assertEqual(metrics.page_edits("kitten", "sitting")[0], 3)


if __name__ == "__main__":
    unittest.main()
