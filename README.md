# Paperleaf

Paperleaf is a free document scanner for Android. It turns your phone camera into a scanner.
You can make a PDF, a Word file or images from paper.

**On iPhone?** Use [Paperleaf Web](https://kairi99.github.io/paperleaf/) in Safari — no App Store needed. On Android, download the app from the [latest release](https://github.com/kairi99/paperleaf/releases/latest) (see Install below).

<p align="center">
  <img src="docs/screenshots/home.png" width="260" alt="Paperleaf home screen">
  <img src="docs/screenshots/edit.png" width="260" alt="Editing a scanned page">
  <img src="docs/screenshots/export.png" width="260" alt="Choosing export formats">
</p>

- Free and open source (GPL-3.0-or-later).
- No ads. No account. No tracking.
- Works offline. The app has no internet permission, so it cannot send anything anywhere.

## What it does

- Scan with the camera: **Auto** or **Manual** capture, zoom and flash.
- **ID card** mode puts the front and back on one page.
- Import photos from the gallery.
- Six filters: Original, Enhance, Lighten, Eco, B&W and Greyscale.
- Adjust corners, rotate, reorder and delete pages.
- Export as PDF and/or images in one go, with an optional watermark, then share or download.
- Works offline after your first visit. Available in English and Spanish.

**Add it to your Home Screen:**

1. Open <https://kairi99.github.io/paperleaf/> in **Safari**.
2. Tap the **Share** button (the square with an arrow pointing up).
3. Scroll down and tap **Add to Home Screen**.
4. Tap **Add**. Paperleaf now has its own icon and opens full screen, like an app.
5. The first time you scan, tap **Allow** when Safari asks to use the camera.

Limits:

- Nothing is saved. Pages are kept only until you share them.
- Built and tested for iPhone Safari.
- Still missing compared with the Android app: saved scans, signatures, password PDFs, text recognition / searchable PDFs and Word export.

### Privacy

- Nothing is uploaded or saved. All processing happens on your phone. Only your Auto/Manual capture choice is remembered on the phone, never your scans.
- The app's own files are downloaded from GitHub Pages, so GitHub can see that the page was visited (IP address, time and browser). It never sees your scans.
- Updates arrive automatically from this repository, so the repository is the app's trust anchor.

## Install

1. Download the APK from the [latest release](https://github.com/kairi99/paperleaf/releases/latest).
2. Pick the right file:
   - **arm64-v8a**: most phones made in the last several years. Pick this one if you are not sure.
   - **armeabi-v7a**: older 32-bit phones.
3. Open the APK. When Android asks, allow installs from your browser or files app.

Paperleaf needs Android 8.0 or newer.

To verify the download, compare its checksum with `SHA256SUMS` from the same release
(`sha256sum -c SHA256SUMS`). The signing certificate SHA-256 is
`5151272d68c53d2f40c9d5b378303c16088962a87b7a35d21501f51b0ac620e2`
(check with `apksigner verify --print-certs`).

Building from source: see [docs/BUILDING.md](docs/BUILDING.md).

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

`NOTICE` lists all credits and licences. Licence notes for the bundled AI models are in [docs/LICENCES.md](docs/LICENCES.md).
