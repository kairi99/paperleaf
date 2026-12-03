# SPDX-License-Identifier: GPL-3.0-or-later
import importlib.util
import unittest
from pathlib import Path

_path = Path(__file__).resolve().parents[1] / "check_apk.py"
_spec = importlib.util.spec_from_file_location("check_apk", _path)
check = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(check)

GOOD_REPORT = ("releaseRuntimeClasspath - Runtime classpath of compilation 'release'.\n"
               "+--- project :imaging\n\nBUILD SUCCESSFUL in 5s\n")


class CheckApkTest(unittest.TestCase):
    def test_only_allowed_permissions_pass(self):
        found = {"android.permission.CAMERA", "x.y.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
                 "android.permission.INTERNET"}
        self.assertEqual(check.bad_permissions(found, "x.y"), {"android.permission.INTERNET"})

    def test_google_services_are_rejected(self):
        report = ("+--- com.google.android.gms:play-services-base:1\n"
                  "+--- com.google.mlkit:common:1\n+--- com.google.firebase:firebase-common:1\n"
                  "+--- com.google.ai.edge.litert:litert:1.4.1")
        self.assertEqual(check.bad_dependencies(report),
                         {"com.google.android.gms", "com.google.mlkit", "com.google.firebase"})

    def test_64_bit_libraries_need_16k_alignment(self):
        libs = {"lib/arm64-v8a/a.so": [4096], "lib/arm64-v8a/b.so": [16384],
                "lib/armeabi-v7a/c.so": [4096]}
        self.assertEqual(check.bad_alignments(libs), {"lib/arm64-v8a/a.so"})

    def test_permissions_include_sdk_23_but_not_declarations(self):
        out = ("package: x.y\n"
               "uses-permission: name='android.permission.CAMERA'\n"
               "uses-permission-sdk-23: name='android.permission.INTERNET'\n"
               "permission: x.y.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION\n"
               "permission: android.permission.RECORD_AUDIO\n")
        self.assertEqual(check.parse_permissions(out),
                         {"android.permission.CAMERA", "android.permission.INTERNET"})

    def test_dependency_groups_match_whole_groups_only(self):
        report = ("+--- com.example:firebase-notes:1\n"
                  "+--- com.google.firebase.extra:x:1\n"
                  "+--- io.sentry:sentry-android:7\n")
        self.assertEqual(check.bad_dependencies(report),
                         {"com.google.firebase", "io.sentry"})

    def test_invalid_dependency_report_is_rejected(self):
        self.assertIsNone(check.report_problem(GOOD_REPORT))
        for bad in ["", "BUILD FAILED in 2s\n",
                    "debugRuntimeClasspath - x\nBUILD SUCCESSFUL in 1s\n",
                    "releaseRuntimeClasspath - x\n"]:
            self.assertIsNotNone(check.report_problem(bad), bad)

    def test_library_without_load_segment_fails(self):
        libs = {"lib/x86_64/a.so": [], "lib/arm64-v8a/b.so": [16384]}
        self.assertEqual(check.bad_alignments(libs), {"lib/x86_64/a.so"})

    def test_replacement_dependencies_are_checked(self):
        bad = "+--- org.ok:lib:1 -> com.google.firebase:firebase-common:22\n"
        self.assertEqual(check.bad_dependencies(bad), {"com.google.firebase"})
        self.assertEqual(check.bad_dependencies("+--- a:b:1 -> 2\n+--- c:d -> 3 (*)\n"), set())

    def test_unrecognised_permission_output_fails(self):
        ok = "package: x\nuses-permission: name='android.permission.CAMERA'\n"
        self.assertEqual(check.permission_problems(ok), [])
        self.assertTrue(check.permission_problems("uses-permission: android.permission.CAMERA\n"))
        self.assertTrue(check.permission_problems(""))
        self.assertTrue(check.permission_problems("package: x\nuses-permission: name='x.Y'\n"))

    @staticmethod
    def _provider(exported, authority, name="androidx.core.content.FileProvider"):
        ns = "http://schemas.android.com/apk/res/android"
        lines = ["          E: provider (line=47)", f'            A: {ns}:name(0x01010003)="{name}" (Raw: "{name}")']
        if exported is not None:
            lines.append(f"            A: {ns}:exported(0x01010010)={'true' if exported else 'false'}")
        lines.append(f'            A: {ns}:authorities(0x01010018)="{authority}" (Raw: "{authority}")')
        lines.append(f'              E: meta-data (line=52)\n                A: {ns}:name(0x01010003)="x" (Raw: "x")')
        return "\n".join(lines) + "\n"

    def test_nonexported_provider_allowed(self):
        xml = self._provider(False, "io.x.exports") + self._provider(False, "io.x.androidx-startup", "androidx.startup.InitializationProvider")
        self.assertEqual(check.provider_problems(xml, "io.x"), [])
        self.assertEqual(check.provider_problems("          E: service (line=5)\n", "io.x"), [])

    def test_exported_provider_rejected(self):
        self.assertTrue(check.provider_problems(self._provider(True, "io.x.exports"), "io.x"))
        self.assertTrue(check.provider_problems(self._provider(None, "io.x.exports"), "io.x"))
        # a different or foreign authority is not the Share provider, even when not exported
        self.assertTrue(check.provider_problems(self._provider(False, "io.x.other"), "io.x"))
        self.assertTrue(check.provider_problems(self._provider(False, "evil.exports"), "io.x"))

    def test_apk_without_native_libraries_fails(self):
        self.assertIsNotNone(check.libs_problem({}))
        self.assertIsNone(check.libs_problem({"lib/arm64-v8a/a.so": [16384]}))

    def test_unreadable_load_line_makes_library_unreadable(self):
        good = "  LOAD 0x0 0x0 0x0 0x10 0x10 R 0x4000\n  LOAD 0x1 0x1 0x1 0x10 0x10 RW 0x4000\n"
        self.assertEqual(check.parse_load_alignments(good), [0x4000, 0x4000])
        mixed = good + "  LOAD 0x2 0x2 0x2 0x10 0x10 RW 1000\n"
        self.assertEqual(check.parse_load_alignments(mixed), [])
        self.assertEqual(check.parse_load_alignments("no segments here"), [])


if __name__ == "__main__":
    unittest.main()


class DistinctVersionCodes(unittest.TestCase):
    def test_releaseApksHaveDistinctVersionCodes(self):
        codes = {"a.apk": 11, "b.apk": 12, "c.apk": 11}
        check.version_code = lambda apk: codes[str(apk)]
        self.assertEqual(check.releaseApksHaveDistinctVersionCodes(["a.apk", "b.apk"]), [])
        self.assertTrue(check.releaseApksHaveDistinctVersionCodes(["a.apk", "c.apk"]))
