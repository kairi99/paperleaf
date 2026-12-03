# How Paperleaf works

Paperleaf is a free, ad-free document scanner for Android 8.0 and later. It has no account, no cloud and no tracking. Everything happens on the phone.

## Scanning

The camera screen uses CameraX. Recent preview frames go to the FairScan segmentation model (a small LiteRT model) off the main thread, and old frames are skipped if it falls behind. The model finds the page area, geometry finds the four corners, and several steady results in a row confirm them. In Auto mode the photo is taken once the outline has held still for about a second, and not again until the page has left or clearly changed. Detection runs again on the full-size photo, so the corners are not taken from the preview. If no page is found, the whole image is used and the person can fix the corners by hand. Photos can also be imported. ID card mode puts both sides on one page.

## Editing and filters

Each page keeps its original photo, its corners and its rotation. The straightened page is made with OpenCV, and filters (Original, Enhance, Lighten, Eco, Greyscale, B&W) are applied on top. The original is never changed, so filters can be switched at any time.

## Text recognition

Tesseract (through Tesseract4Android) reads English and Spanish. The language files are bundled, so OCR works offline.

## Export

- **PDF:** one scan per page, made with PdfBox-Android. With "searchable text" on, the OCR words are added as invisible text lined up with the image. A PDF can be protected with a password. The password is held in memory for that one export, then cleared. It is never saved or logged, and a forgotten password cannot be recovered.
- **Word:** the PP-DocLayout-S model (converted to LiteRT) marks areas of the page such as headings, text, pictures and tables, in reading order. Text areas become editable text, and pictures and tables become images cropped from the straightened photo. A check screen lets people switch an area between Text and Picture. Our own small writer builds a real .docx (a ZIP of XML files) with Word styles, instead of adding a large library. Handwriting stays a picture.
- **Image:** one JPEG per page.
- An optional watermark is added only to exported copies, never to the saved scans.

## Signatures

People draw up to three signatures in black or blue ink and place one on a page by dragging or with move and size buttons. A signature is page data stored in the app's private storage and drawn after the filters, so a filter never changes it.

## Storage

Documents live in the app's private storage, one folder per document with the original photos and a versioned JSON file for the page data. Exports are built in temporary files with progress and Cancel. Success is only reported after Android confirms the save. A failed export leaves the scans unchanged.

## Privacy and permissions

The app asks only for the camera, and only when someone first taps Scan. If it is refused, photo import still works. The app does not request internet access, and an automated check (`tools/check_apk.py`) fails the build if the merged manifest contains it. There are no Google Play Services, ML Kit, Firebase, analytics or crash reporting libraries. Models, language files and fonts are pinned by SHA-256 in `tools/models.sha256`.

## Code layout

- `app/`: Compose screens, camera, models, OCR, storage and exports.
- `imaging/`: image processing, kept free of Android classes where possible so it can be tested on a PC.
- `tools/`: release checks and helper scripts.

Licences: see `NOTICE`.
