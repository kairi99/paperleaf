# Paperleaf

Paperleaf is a free document scanner for Android. It turns your phone camera into a scanner.
You can make a PDF, a Word file or images from paper.

<p align="center">
  <img src="docs/screenshots/home.png" width="260" alt="Paperleaf home screen">
  <img src="docs/screenshots/edit.png" width="260" alt="Editing a scanned page">
  <img src="docs/screenshots/export.png" width="260" alt="Choosing export formats">
</p>

- Free and open source (GPL-3.0-or-later).
- No ads. No account. No tracking.
- Works offline. The app has no internet permission, so it cannot send anything anywhere.

## What it does

- Scan pages with the camera. Capture is automatic or manual. There is a mode for ID cards (front and back).
- Import photos from your gallery.
- Fix pages: move the corners, rotate, choose a filter, retake, reorder, delete.
- Export as PDF, Word or Image. You can pick more than one format at once.
- Make PDFs searchable, add a watermark, or lock a PDF with a password.
- Copy the text from a scan (English and Spanish).
- Draw a signature and place it on a page.
- Use it in English or Spanish.

See the [user guide](docs/USER-GUIDE.md) (English and Spanish).

## Privacy

- The camera is used only to scan your pages.
- Everything happens on your phone. Text is recognised on the phone too.
- Scans and signatures stay on your phone until you export or share them.
- Uninstalling the app, or moving to a new phone, removes your scans. Export what you want to keep.

## Install

There is no release yet. When there is one, you will find APK files on the project's GitHub page
(github.com/kairi99). Each release will offer one APK per processor type:

- **arm64-v8a**: most phones made in the last several years. Pick this one if you are not sure.
- **armeabi-v7a**: older 32-bit phones.

To check which one you need, install an app such as "CPU-Z" or "Droid Hardware Info" and look at
the "supported ABIs" or "architecture" line. If it lists arm64-v8a, choose arm64-v8a.

To install, open the APK on your phone. Android will ask you to allow installs from that source.
Paperleaf needs Android 8.0 or newer.

## Building

You need:

- JDK 21 (set `JAVA_HOME` to it).
- The Android SDK, platform 37 and build-tools 37.0.0. Set `ANDROID_HOME` to it.
  You must read and accept Google's SDK licence yourself (for example with `sdkmanager --licenses`).
  This repository does not do it for you, and Gradle does not download SDK packages on its own.
- Python 3 for the checks.

Set `JAVA_HOME` and `ANDROID_HOME`, then `source tools/env.sh` adds the tools to your `PATH`.

The app ID and name are set in `gradle.properties` (`scanner.appId`, `scanner.appName`).
The app ID is `io.github.kairi99.paperleaf`. The build stops if either value is missing.

```bash
./gradlew assembleRelease
```

This makes one APK per processor in `app/build/outputs/apk/release/`.

**Small PCs.** Gradle is set to use up to 2 GB of memory (`org.gradle.jvmargs` in `gradle.properties`).
On a PC with little memory, close other programs, or run `./gradlew --no-daemon assembleRelease`.

**Signed or unsigned.** Release APKs are signed with a key you keep on your own computer, outside the repository.

1. Run `tools/create-release-key.sh` in your own terminal. It asks for a public name (shown in every
   APK, so not a real name) and a password of at least 12 characters, then creates
   `~/.config/paperleaf/paperleaf-release.jks` and `~/.config/paperleaf/signing.properties`. It never
   overwrites an existing key.
2. **Back up the `.jks` file and the password** somewhere safe, off this computer. If you lose them you
   can never publish an update that installs over the old app. Never share or commit them.
3. Run `./gradlew assembleRelease`. To read the file from another place, set
   `PAPERLEAF_SIGNING_PROPERTIES=/path/to/signing.properties`.

Manual alternative: create the key with `keytool -genkeypair -keystore paperleaf-release.jks
-storetype PKCS12 -alias paperleaf -keyalg RSA -keysize 4096 -validity 10000` (the name fields are
public), then write `signing.properties` yourself with `storeFile` (absolute path), `storePassword`,
`keyAlias=paperleaf` and `keyPassword`. PKCS12 uses one password, so the two passwords are equal.
Double any backslash in values.

If the file is missing, the build still succeeds but the APKs are unsigned
(`app-<abi>-release-unsigned.apk`); it never falls back to the debug key. Android will not install an
unsigned APK. Check a signed APK with `apksigner verify --print-certs` and `zipalign -c -P 16 4`.

### Tests and release checks

```bash
source tools/env.sh

# Build the two release APKs and write the dependency report
./gradlew :app:assembleRelease :app:dependencies --configuration releaseRuntimeClasspath > .gradle/scanner-deps.txt

# Tests
./gradlew :imaging:test
python3 -I -m unittest discover -s tools/tests -p 'test_*apk.py' -v
python3 -I -m unittest discover -s tools/tests -p 'test_launcher_icon.py' -v
python3 -I -m unittest discover -s tools/tests -p 'test_release_keeps_jni_classes.py' -v

# Model and language file checksums (3 files)
sha256sum -c tools/models.sha256

# Release checks, once per APK
APP_ID=$(sed -n 's/^scanner.appId=//p' gradle.properties)
for abi in arm64-v8a armeabi-v7a; do
  python3 -I tools/check_apk.py --apk "app/build/outputs/apk/release/app-$abi-release.apk" \
    --dependencies .gradle/scanner-deps.txt --app-id "$APP_ID" \
    --mapping app/build/outputs/mapping/release/mapping.txt \
    --other-apk "app/build/outputs/apk/release/app-$([ $abi = arm64-v8a ] && echo armeabi-v7a || echo arm64-v8a)-release.apk" || exit 1
done
```

Project layout: `app/` is the Android app, `imaging/` is the image-processing library,
`tools/` holds the checks and helper scripts. An overview of how the app works is in
[docs/DESIGN.md](docs/DESIGN.md).

## Known limits

- Handwriting does not turn into text in Word. It is kept as a picture.
- Tables are kept as pictures in Word, not as tables.
- In Word, a signature on a page of text may sit a little off from where you placed it.
- Paperleaf is not yet tested on Android 8 to 10.
- Paperleaf cannot recover a forgotten PDF password. Keep it somewhere safe.

## Roadmap

See [docs/ROADMAP.md](docs/ROADMAP.md) for planned future work.

## Licence and credits

Paperleaf is licensed under GPL-3.0-or-later. See `LICENSE`.

Paperleaf is built on [FairScan](https://github.com/pynicolas/FairScan) by the FairScan authors
(GPL-3.0-or-later). Its page detection and image-processing code, and its page-finding model, come
from FairScan. Thank you to them.

`NOTICE` lists all credits and licences. Two licence notes, in short:

- The FairScan page-finding model was trained on photos under a non-commercial licence (CC BY-NC-SA 4.0). It is unclear whether that licence reaches the model.
- The training data of the PP-DocLayout-S model (used to find pictures and text on a page for Word) is not fully known.
