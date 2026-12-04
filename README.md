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

- Scan pages with the camera. Capture is manual by default (automatic is in Settings). Pinch to zoom. There is a mode for ID cards (front and back).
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
