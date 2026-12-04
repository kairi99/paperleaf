# Building Paperleaf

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
[DESIGN.md](DESIGN.md).

## Building Paperleaf Web

```bash
cd web
npm ci
npm test        # unit tests
npm run build   # type-checks and writes dist/
npm run e2e     # browser tests; needs Playwright browsers (npx playwright install chromium webkit)
```

`web/dist/` is what GitHub Pages serves.
