# Licence review

This is a plain-English check of what ships in the release APK, not legal advice. Paperleaf itself is GPL-3.0-or-later. "Compatible" means: a permissive or GPL-family licence that is generally treated as combinable with GPLv3 (Apache-2.0 is compatible with GPLv3, not with GPLv2-only). The full texts and notices are in `NOTICE` (copied to `app/src/main/res/raw/notice.txt`, shown under Open source licences). Method: resolved `releaseRuntimeClasspath`, POM `<licenses>`, files inside the AARs and the release APK, strings inside the `.so` files, and model cards.

| Component | Version | Where | Licence | GPLv3+ compatible | Notice required | Source |
|---|---|---|---|---|---|---|
| FairScan code (imaging, detection) | commit 23870bd | Kotlin sources | GPL-3.0-or-later | yes | yes, headers kept | https://github.com/pynicolas/FairScan |
| FairScan segmentation model | v1.2.0 | assets/*.tflite | GPLv3 (no "or later" stated) | yes for GPLv3; training data unclear | yes | https://github.com/pynicolas/fairscan-segmentation-model |
| PP-DocLayout-S (LiteRT conversion) | onnx2tf 2.6.9 conversion | assets/pp-doclayout-s.tflite | Apache-2.0 (model card) | yes; training data unknown | yes | https://huggingface.co/PaddlePaddle/PP-DocLayout-S |
| Tesseract (libtesseract.so, incl. static LLVM libomp) | 5.5.1 | AAR native | Apache-2.0; libomp Apache-2.0 with LLVM exception | yes | yes | https://github.com/tesseract-ocr/tesseract |
| Tesseract4Android | 4.9.0 | Gradle | Apache-2.0 | yes | yes | https://github.com/adaptech-cz/Tesseract4Android |
| Leptonica | 1.85.0 | libleptonica.so | BSD-2-style | yes | yes (copyright + disclaimer) | http://www.leptonica.org |
| IJG libjpeg | 9f | libjpeg.so | IJG licence | yes (FSF lists it GPL-compatible) | yes, the IJG sentence | https://ijg.org |
| libpng | 1.6.48 (Tesseract), 1.6.43 (inside OpenCV) | libpngx.so, OpenCV | PNG Reference Library v2 | yes | yes | http://www.libpng.org |
| tessdata_fast eng, spa | commit 8741641 | assets/tessdata | Apache-2.0 | yes | yes | https://github.com/tesseract-ocr/tessdata_fast |
| OpenCV | 4.12.0 | org.opencv:opencv, libopencv_java4.so | Apache-2.0 | yes | no NOTICE file exists; licence text | https://github.com/opencv/opencv |
| OpenCV bundled libs: libjpeg-turbo, libwebp, libtiff, openjp2, protobuf, oneTBB, ITT notify, KleidiCV, carotene, ADE, cpufeatures | per OpenCV 4.12.0 3rdparty | inside libopencv_java4.so | IJG + BSD-3 + zlib; BSD-3; libtiff; BSD-2; BSD-3; Apache-2.0; BSD-3 or GPLv2; Apache-2.0 | yes (ITT notify: use the BSD option) | copyright/disclaimer for the BSD ones | OpenCV `3rdparty/` at tag 4.12.0 |
| LiteRT | 1.4.1 | libtensorflowlite_jni.so, litert-* | Apache-2.0 | yes | LICENSE only, no NOTICE in the AAR | https://github.com/google-ai-edge/LiteRT |
| libc++_shared | NDK (clang 18) | native | Apache-2.0 with LLVM exception | yes | yes | https://libcxx.llvm.org |
| PdfBox-Android | 2.0.27.0 | Gradle | Apache-2.0 | yes | yes, PDFBox NOTICE reproduced | https://github.com/TomRoush/PdfBox-Android |
| Adobe glyph lists, CMaps, standard-14 AFM | in PdfBox-Android | assets/com/tom_roush | Adobe BSD-3 style | yes | yes (kept inside each file) | headers of the files |
| Liberation Sans Regular | 2.x | assets/com/tom_roush/pdfbox/resources/ttf | SIL OFL 1.1 | yes (font, not linked code) | yes | https://github.com/liberationfonts |
| Unicode data (Scripts.txt, BidiMirroring.txt) | in PdfBox-Android | assets | Unicode License | yes | copyright line | https://www.unicode.org/license.txt |
| Inter | 4.1 | res/font | SIL OFL 1.1 | yes | yes, text in res/raw/inter_ofl.txt | https://github.com/rsms/inter |
| AndroidX (activity, camera, compose, core, lifecycle, media3, navigation, ...) | see tools/runtime-groups.txt | Gradle | Apache-2.0 | yes | no NOTICE files found in the AARs | https://developer.android.com/jetpack |
| Kotlin stdlib, coroutines, atomicfu, JetBrains annotations | 2.4.21 / 1.9.0 / 23.0.0 | Gradle | Apache-2.0 | yes | yes | https://kotlinlang.org |
| Guava, failureaccess, JSR-305, Dagger, javax/jakarta inject, Error Prone, j2objc, AutoValue annotations, JSpecify | see Gradle | Gradle | Apache-2.0 | yes | yes | Maven Central POMs |
| Checker Framework qualifiers | 3.43.0 | Gradle | MIT | yes | yes | https://checkerframework.org |
| Paperleaf Web: FairScan model (ONNX conversion) | same model as v1.2.0, tf2onnx 1.16.1 | web/public/models/*.onnx | GPLv3 (no "or later" stated) | yes for GPLv3; training data unclear | yes | https://github.com/pynicolas/fairscan-segmentation-model |
| Paperleaf Web: ONNX Runtime Web | 1.31.1 | web/public/vendor/ort | MIT | yes | yes | https://github.com/microsoft/onnxruntime |
| Paperleaf Web: pdf-lib | 1.17.1 | bundled in the page | MIT | yes | yes | https://github.com/Hopding/pdf-lib |
| Paperleaf Web: Inter font (Latin subset) | 4.1 | web/src/ui/inter-var.woff2 | SIL OFL 1.1 | yes | yes | https://github.com/rsms/inter |

Not in the APK: tessdata_best, DejaVu and Liberation test fonts, the ONNX file, Python test packages, desktop PDFBox, Bouncy Castle (excluded), litert-gpu (in the Gradle cache but not on the release classpath).

## Notes on the two models

1. FairScan segmentation model: the model is GPLv3, but its training photos are CC BY-NC-SA 4.0 (non-commercial, share-alike), and whether that licence reaches the trained model is unsettled. Paperleaf is free of charge, and this point will be reviewed before any commercial use.
2. PP-DocLayout-S: the model card says Apache-2.0 and that it was "trained on a self-built dataset containing Chinese and English papers, magazines, contracts, books, exams and research reports using PicoDet-S", with no licence or source published for that data. The file in the app was converted from a community ONNX copy (https://huggingface.co/stefanj0/PP-DocLayout-S-ONNX) of PaddlePaddle's model; the conversion matched that copy's outputs in tests.

## Smaller notes

LiteRT's native library contains third-party code (XNNPACK, ruy, flatbuffers, Eigen-style parts) that are not listed one by one; OpenCV's bundled library licence texts are referenced, not copied; the ITT notify code is BSD-3 or GPLv2 (we rely on the BSD option); Liberation Sans' exact version string was not confirmed (2.x inferred from the font's copyright lines). None looks incompatible.

## Excluded dependency

- `com.google.android.odml:image:1.0.0-beta1` ("Android Software Development Kit License", not open source) was pulled in by `litert-support`. Our code only uses `FileUtil`, `TensorImage`, `ImageProcessor` and the resize/normalize ops, not the MlImage adapter that needs it, so `app/build.gradle.kts` now excludes the group. It no longer appears on `releaseRuntimeClasspath`; both release APKs pass `tools/check_apk.py` with `--mapping`.
