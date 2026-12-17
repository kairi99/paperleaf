#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Release checks for one APK: permissions, providers, app ID, dependencies, 16 KB alignment."""
import argparse
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

CAMERA = "android.permission.CAMERA"
# Maven groups (and their subgroups) that must never be in the app: Google Play
# services, ML Kit, Firebase, and common analytics / crash-reporting SDKs.
FORBIDDEN_GROUPS = (
    "com.google.android.gms", "com.google.mlkit", "com.google.firebase",
    "com.crashlytics", "io.fabric", "io.sentry", "com.bugsnag", "ch.acra",
    "com.flurry", "com.mixpanel", "com.amplitude", "com.segment", "com.appsflyer",
    "com.adjust", "com.microsoft.appcenter",
)
SIXTY_FOUR_BIT = ("lib/arm64-v8a/", "lib/x86_64/")
MIN_ALIGN = 16384


def bad_permissions(found, app_id):
    return set(found) - {CAMERA, f"{app_id}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}


def parse_permissions(aapt_output):
    pattern = re.compile(r"^uses-permission(?:-sdk-23)?: name='([^']+)'", re.M)
    return set(pattern.findall(aapt_output))


def permission_problems(aapt_output):
    """Fail on unparsable uses-permission lines or a missing CAMERA, so format changes can't pass."""
    problems = [f"unparsable permission line: {line.strip()[:80]}"
                for line in aapt_output.splitlines()
                if line.startswith("uses-permission")
                and not re.match(r"uses-permission(?:-sdk-23)?: name='[^']+'", line)]
    if CAMERA not in parse_permissions(aapt_output):
        problems.append(f"expected permission missing: {CAMERA}")
    return problems


def parse_providers(xmltree):
    """(exported, authorities) of each <provider> in `aapt2 dump xmltree` output; exported is None when not declared."""
    providers = []
    indent = None
    for line in xmltree.splitlines():
        lead = len(line) - len(line.lstrip())
        stripped = line.strip()
        if stripped.startswith("E: provider"):
            providers.append([None, ""])
            indent = lead
        elif stripped.startswith("E: "):
            indent = None if indent is None or lead <= indent else indent
        elif indent is not None and lead == indent + 2:
            m = re.search(r":(exported|authorities)\([^)]*\)=\"?([^\" ]*)", stripped)
            if m and m.group(1) == "exported":
                providers[-1][0] = m.group(2) == "true"
            elif m:
                providers[-1][1] = m.group(2)
    return [tuple(p) for p in providers]


def provider_problems(xmltree, app_id):
    """Every provider must be not exported. Only the app's own `.exports` (Share) and AndroidX start-up providers are allowed."""
    allowed = {f"{app_id}.exports", f"{app_id}.androidx-startup"}
    problems = []
    for exported, authority in parse_providers(xmltree):
        if exported is not False:
            problems.append(f"provider is exported or does not say: {authority or '?'}")
        if authority not in allowed:
            problems.append(f"unexpected provider authority: {authority or '?'}")
    return problems


def report_problem(report):
    """Return why this is not a successful releaseRuntimeClasspath report, or None."""
    if not re.search(r"^releaseRuntimeClasspath - ", report, re.M):
        return "no releaseRuntimeClasspath section"
    if "BUILD FAILED" in report or not re.search(r"^BUILD SUCCESSFUL", report, re.M):
        return "report does not end in BUILD SUCCESSFUL"
    return None


def bad_dependencies(report):
    found = set()
    for line in report.splitlines():
        m = re.match(r"^[\s|+\\\-]*([A-Za-z0-9_.\-]+):[A-Za-z0-9_.\-]+", line)
        if not m:
            continue
        groups = [m.group(1)]
        # "a:b:1 -> c:d:2" replaces the module; "a:b:1 -> 2" only changes the version
        replacement = re.search(r"->\s*([A-Za-z0-9_.\-]+):[A-Za-z0-9_.\-]+", line)
        if replacement:
            groups.append(replacement.group(1))
        for group in groups:
            for bad in FORBIDDEN_GROUPS:
                if group == bad or group.startswith(bad + "."):
                    found.add(bad)
    return found


def bad_alignments(load_alignments):
    return {name for name, aligns in load_alignments.items()
            if name.startswith(SIXTY_FOUR_BIT) and (not aligns or min(aligns) < MIN_ALIGN)}


def libs_problem(libs):
    return None if libs else "APK has no native libraries (lib/<abi>/*.so)"


def parse_load_alignments(readelf_text):
    """LOAD alignments from readelf -lW; [] if there is no LOAD line or any one is unreadable."""
    lines = [l for l in readelf_text.splitlines() if re.match(r"\s*LOAD\b", l)]
    aligns = [re.search(r"\s(0x[0-9a-fA-F]+)\s*$", l) for l in lines]
    return [int(a.group(1), 16) for a in aligns] if all(aligns) else []


def version_code(apk):
    m = re.search(r"versionCode='(\d+)'", run(["aapt2", "dump", "badging", str(apk)]))
    if not m:
        raise RuntimeError(f"no versionCode in badging of {apk}")
    return int(m.group(1))


def releaseApksHaveDistinctVersionCodes(apks):
    """Problems if two split APKs share a versionCode (the installer would treat them as the same build)."""
    codes = {str(a): version_code(a) for a in apks}
    return [f"same versionCode {c} in: {', '.join(n for n, v in codes.items() if v == c)}"
            for c in sorted(set(codes.values())) if list(codes.values()).count(c) > 1]


# Classes native code or the loader reaches by name: original name -> a native method it must still have (None: just present).
JNI_NEEDED = {
    "org.opencv.core.Mat": "nGet",
    "org.opencv.core.CvException": None,
    "com.googlecode.tesseract.android.TessBaseAPI": "nativeInitOem",
    "org.tensorflow.lite.NativeInterpreterWrapper": "createInterpreter",
    "org.tensorflow.lite.Interpreter": None,
    "com.tom_roush.pdfbox.pdmodel.PDDocument": None,
    "com.tom_roush.pdfbox.pdmodel.encryption.StandardSecurityHandler": None,
    "com.tom_roush.pdfbox.pdmodel.encryption.SecurityHandlerFactory": None,
}


def dex_natives(dexdump_text):
    """{class descriptor: set of native method names} from dexdump output."""
    natives, current = {}, None
    for line in dexdump_text.splitlines():
        m = re.match(r"\s*Class descriptor\s*: '(.*)'", line)
        if m:
            current = natives.setdefault(m.group(1), set())
        m = re.match(r"\s*name\s*: '(\w+)'", line)
        if m:
            name = m.group(1)
        if current is not None and re.match(r"\s*access\s*: .*NATIVE", line):
            current.add(name)
    return natives


def mapped_names(mapping_text):
    """{original class name: name in the release DEX} from an R8 mapping.txt."""
    return {m.group(1): m.group(2) for m in re.finditer(r"^(\S+) -> (\S+):$", mapping_text, re.M)}


def jni_problems(natives, mapping_text):
    """Why the release DEX lost a class (or its native method) that native code needs."""
    names, problems = mapped_names(mapping_text), []
    for cls, native in JNI_NEEDED.items():
        desc = "L" + names.get(cls, cls).replace(".", "/") + ";"
        if (cls.startswith("com.tom_roush.") or cls == "org.opencv.core.CvException") and names.get(cls, cls) != cls:  # found by name
            problems.append(f"{cls} was renamed")
        if desc not in natives:
            problems.append(f"release DEX lacks {cls}")
        elif native and native not in natives[desc]:
            problems.append(f"{cls} lost native method {native}")
    return problems


def release_dex_natives(apk):
    with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as tmp:
        text = ""
        for i, n in enumerate(n for n in z.namelist() if re.fullmatch(r"classes\d*\.dex", n)):
            f = Path(tmp) / f"{i}.dex"
            f.write_bytes(z.read(n))
            text += run(["dexdump", str(f)])
    return dex_natives(text)


def run(args):
    result = subprocess.run(args, capture_output=True, text=True, errors="replace", timeout=120, check=False)
    if result.returncode != 0:
        raise RuntimeError(f"{args[0]} failed ({result.returncode}): {result.stderr.strip()[:300]}")
    return result.stdout


def load_alignments(apk):
    """Map each lib/*.so in the APK to its LOAD alignments. Entries are written under
    generated names, never their own paths."""
    out = {}
    with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as tmp:
        for i, info in enumerate(n for n in z.infolist() if n.filename.startswith("lib/")
                                 and n.filename.endswith(".so")):
            target = Path(tmp) / f"{i}.so"
            target.write_bytes(z.read(info))
            try:
                text = run(["readelf", "-lW", str(target)])
                out[info.filename] = parse_load_alignments(text)
            except (RuntimeError, subprocess.SubprocessError, OSError):
                out[info.filename] = []
    return out


def check(apk, deps, app_id):
    problems = []
    for label, path in (("APK", apk), ("dependency report", deps)):
        if not path.is_file() or path.stat().st_size == 0:
            problems.append(f"{label} is missing or empty: {path}")
    if problems:
        return problems
    try:
        package = run(["aapt2", "dump", "packagename", str(apk)]).strip()
        if package != app_id:
            problems.append(f"app ID is {package}, expected {app_id}")
        perm_text = run(["aapt2", "dump", "permissions", str(apk)])
        problems += permission_problems(perm_text)
        perms = parse_permissions(perm_text)
        problems += [f"unexpected permission: {p}" for p in sorted(bad_permissions(perms, app_id))]
        problems += provider_problems(run(["aapt2", "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)]), app_id)
        libs = load_alignments(apk)
        if libs_problem(libs):
            problems.append(libs_problem(libs))
        problems += [f"not 16 KB aligned or unreadable: {n}" for n in sorted(bad_alignments(libs))]
        run(["zipalign", "-c", "-P", "16", "4", str(apk)])
    except (RuntimeError, subprocess.SubprocessError, OSError, zipfile.BadZipFile) as e:
        problems.append(f"check could not run: {e}")
    try:
        report = deps.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as e:
        return problems + [f"dependency report unreadable: {e}"]
    why = report_problem(report)
    if why:
        problems.append(f"dependency report invalid: {why}")
    problems += [f"forbidden dependency group: {g}" for g in sorted(bad_dependencies(report))]
    return problems


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--apk", type=Path, required=True)
    p.add_argument("--dependencies", type=Path, required=True)
    p.add_argument("--app-id", required=True)
    p.add_argument("--other-apk", type=Path, action="append", default=[],
                   help="another split APK; its versionCode must differ from --apk's")
    p.add_argument("--mapping", type=Path, help="R8 mapping.txt of this release build; checks the JNI classes survived")
    a = p.parse_args()
    problems = check(a.apk, a.dependencies, a.app_id)
    if a.mapping:
        try:
            problems += jni_problems(release_dex_natives(a.apk), a.mapping.read_text(encoding="utf-8"))
        except (RuntimeError, subprocess.SubprocessError, OSError, zipfile.BadZipFile) as e:
            problems.append(f"JNI class check could not run: {e}")
    if a.other_apk:
        try:
            problems += releaseApksHaveDistinctVersionCodes([a.apk, *a.other_apk])
        except (RuntimeError, subprocess.SubprocessError, OSError) as e:
            problems.append(f"versionCode check could not run: {e}")
    for problem in problems:
        print(f"FAIL: {problem}")
    if problems:
        return 1
    print(f"OK: {a.apk.name} passed all release checks")
    return 0


if __name__ == "__main__":
    sys.exit(main())
