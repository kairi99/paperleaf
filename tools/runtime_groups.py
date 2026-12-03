# SPDX-License-Identifier: GPL-3.0-or-later
"""Print the Maven groups on the release runtime classpath, from `gradlew :app:dependencies
--configuration releaseRuntimeClasspath` output on stdin. Redirect into tools/runtime-groups.txt."""
import re
import sys

groups = set()
for line in sys.stdin:
    m = re.match(r"^[|+\\ -]*--- ([\w.\-]+):[\w.\-]+:", line)
    if m and not line.rstrip().endswith("(c)"):
        groups.add(m[1])
print("\n".join(sorted(groups)))
