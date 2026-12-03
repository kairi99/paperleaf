# SPDX-License-Identifier: GPL-3.0-or-later
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class LicenceList(unittest.TestCase):
    def test_licenceListMatchesDependencies(self):
        notice = (ROOT / "app/src/main/res/raw/notice.txt").read_text()
        groups = (ROOT / "tools/runtime-groups.txt").read_text().split()
        self.assertGreater(len(groups), 40)
        self.assertEqual([g for g in groups if g not in notice], [])

    def test_in_app_notice_is_a_copy_of_NOTICE(self):
        self.assertEqual((ROOT / "NOTICE").read_text(), (ROOT / "app/src/main/res/raw/notice.txt").read_text())
