# SPDX-License-Identifier: GPL-3.0-or-later
"""The signing passwords (read from the local properties file) must not appear in the repo or the build log.
Failures never print the values."""
import os
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class NoSecretsInRepo(unittest.TestCase):
    def test_noSecretsInRepo(self):
        props = os.environ.get("PAPERLEAF_SIGNING_PROPERTIES")
        if not props or not Path(props).is_file():
            self.skipTest("no signing properties file")
        values = {}
        for line in Path(props).read_text(encoding="utf-8").splitlines():
            key, sep, value = line.partition("=")
            if sep:
                values[key.strip()] = value.strip()
        secrets = [values[k].encode() for k in ("storePassword", "keyPassword") if values.get(k)]
        self.assertTrue(secrets, "properties file has no passwords")
        names = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True).stdout.split(b"\0")
        files = [ROOT / n.decode() for n in names if n] + [ROOT / "app/build.gradle.kts"]
        log = os.environ.get("PAPERLEAF_BUILD_LOG")
        if log:
            files.append(Path(log))
        leaks = [str(f) for f in files if f.is_file() and any(s in f.read_bytes() for s in secrets)]
        self.assertEqual(leaks, [], "a signing password appears in these files")


if __name__ == "__main__":
    unittest.main()
