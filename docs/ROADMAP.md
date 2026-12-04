# Roadmap

Ideas for future versions of Paperleaf.

## Better handwriting in Word export
When the text reader is unsure about a line, Paperleaf keeps that line as a picture instead of risking wrong text. The confidence limit that decides this (`LINE_PICTURE_LIMIT` in `app/src/main/kotlin/io/github/kairi99/scanner/word/LayoutAreas.kt`) should be tuned using openly licensed handwritten sample pages, so more handwriting becomes editable text without more mistakes.

## Editable tables in Word
Tables are exported as pictures today. Exporting them as real Word tables would let people edit the cells.

## Check field labels with TalkBack on more devices
An instrumented test (`app/src/androidTest/kotlin/io/github/kairi99/scanner/FieldLabelsTest.kt`) covers the text-field labels. They should also be checked by hand with TalkBack on more devices, so the app works well for people who use a screen reader.

## Test on Android 8 to 10 and more devices
Paperleaf has not yet been tested on Android 8 to 10, or on a wide range of phones and screen sizes. More testing will find layout and compatibility problems.

## Test Word files in Microsoft Word
Exported Word files have so far been checked with LibreOffice. They should also be opened in Microsoft Word to confirm they look the same.

## More OCR languages
Only English and Spanish are included. More languages would make Paperleaf useful to more people.

## Search inside scans
Searching the text of saved scans would make it quicker to find a document.

## Signatures with digital certificates
Signatures are drawn today. Signing with a digital certificate would let others verify who signed and that the PDF has not changed.

## Publish on F-Droid
Listing Paperleaf on F-Droid would make it easy to install and update from a trusted open-source store.

## Paperleaf Web
Bring the remaining Android features to the iPhone web app (filters, import, image export, watermark, auto capture, ID cards, saved scans, signatures, password PDFs, text recognition, Word).
