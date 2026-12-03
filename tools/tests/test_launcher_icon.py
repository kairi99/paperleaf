# SPDX-License-Identifier: GPL-3.0-or-later
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

RES = Path(__file__).resolve().parents[2] / "app/src/main/res"
A = "{http://schemas.android.com/apk/res/android}"


class LauncherIcon(unittest.TestCase):
    def test_adaptive_icons_reference_existing_valid_layers(self):
        for name in ("ic_launcher", "ic_launcher_round"):
            root = ET.parse(RES / "mipmap-anydpi-v26" / f"{name}.xml").getroot()
            self.assertEqual(root.tag, "adaptive-icon")
            layers = {c.tag: c.get(A + "drawable") for c in root}
            self.assertEqual(set(layers), {"background", "foreground", "monochrome"})
            for ref in layers.values():
                ET.parse(RES / "drawable" / (ref.removeprefix("@drawable/") + ".xml"))


if __name__ == "__main__":
    unittest.main()
