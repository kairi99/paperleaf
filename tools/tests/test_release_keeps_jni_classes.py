# SPDX-License-Identifier: GPL-3.0-or-later
import os
import shutil
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import check_apk  # noqa: E402

DUMP = """  Class descriptor  : 'Lorg/opencv/core/Mat;'
      name          : 'nGet'
      access        : 0x010a (PRIVATE STATIC NATIVE)
"""


class ReleaseKeepsJniClasses(unittest.TestCase):
    def test_missing_classes_and_methods_are_reported(self):
        problems = check_apk.jni_problems(check_apk.dex_natives(DUMP), "")
        self.assertNotIn("release DEX lacks org.opencv.core.Mat", problems)
        self.assertIn("release DEX lacks com.tom_roush.pdfbox.pdmodel.PDDocument", problems)
        problems = check_apk.jni_problems(check_apk.dex_natives(DUMP.replace("nGet", "other")), "")
        self.assertIn("org.opencv.core.Mat lost native method nGet", problems)

    def test_built_release_apk_keeps_them(self):
        out = ROOT / "app/build/outputs/apk/release"
        apk = next((a for a in (out / "app-arm64-v8a-release.apk", out / "app-arm64-v8a-release-unsigned.apk") if a.is_file()), out)
        mapping = ROOT / "app/build/outputs/mapping/release/mapping.txt"
        if not (apk.is_file() and mapping.is_file()):
            self.skipTest("no release build; run ./gradlew :app:assembleRelease first")
        if not shutil.which("dexdump"):
            sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
            found = sorted(Path(sdk).glob("build-tools/*/dexdump"))
            if not found:
                self.skipTest("dexdump not found on PATH or in $ANDROID_HOME/build-tools")
            os.environ["PATH"] = str(found[-1].parent) + os.pathsep + os.environ["PATH"]
        self.assertEqual(check_apk.jni_problems(check_apk.release_dex_natives(apk), mapping.read_text()), [])


if __name__ == "__main__":
    unittest.main()
