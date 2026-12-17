# Only what R8 reported missing. LiteRT, OpenCV, Tesseract4Android, kotlinx.serialization, Compose and Navigation
# ship consumer rules; tools/check_apk.py checks the JNI classes survive in the release DEX.
# PdfBox-Android: Bouncy Castle is excluded on purpose (password/certificate encryption is unused) and the
# optional JPEG 2000 decoder is not shipped.
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
# PdfBox-Android ships no rules: it builds security handlers by reflection and loads fonts/glyph lists by name.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
# OpenCV's native code throws this by name. Without it any OpenCV error aborts the whole app (found in 1.2.0 testing).
-keep class org.opencv.core.CvException { *; }
