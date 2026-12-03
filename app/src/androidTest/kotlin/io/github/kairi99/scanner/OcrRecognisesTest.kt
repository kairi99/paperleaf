// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kairi99.scanner.ocr.MatOcrImage
import io.github.kairi99.scanner.ocr.TessEngine
import io.github.kairi99.scanner.ocr.installBundledTessdata
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File

/**
 * Real Tesseract on generated pages with known words. Phone-only: the PC test setup has no Tesseract (no binary and no
 * binding), and a fake would prove nothing.
 * Run: am instrument -w -e class io.github.kairi99.scanner.OcrRecognisesTest <appId>.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class OcrRecognisesTest {
    private fun read(langs: String, lines: List<String>): List<String> {
        check(OpenCVLoader.initLocal())
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = installBundledTessdata(ctx.assets, File(ctx.cacheDir, "ocr-test").also { it.mkdirs() })
        val bmp = Bitmap.createBitmap(1800, 120 + lines.size * 160, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.WHITE)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 90f; typeface = Typeface.SERIF }
            lines.forEachIndexed { i, l -> drawText(l, 60f, 150f + i * 160f, p) }
        }
        val rgba = Mat().also { Utils.bitmapToMat(bmp, it) }
        val grey = Mat().also { Imgproc.cvtColor(rgba, it, Imgproc.COLOR_RGBA2GRAY) }
        rgba.release(); bmp.recycle()
        val engine = TessEngine(root, langs)
        try {
            val out = engine.recognise(MatOcrImage(grey, listOf(0.0, 0.0, 1.0, 1.0)))
            return out.words.map { it.text }.also { grey.release() }
        } finally {
            engine.close()
        }
    }

    // A word counts as found when some recognised word is within one wrong character of it.
    private fun found(expected: String, got: List<String>) = got.any { g -> g.length == expected.length && g.zip(expected).count { (a, b) -> a != b } <= 1 }

    @Test fun recognisesEnglishAndSpanishPage() {
        val words = read("eng+spa", listOf("The quick brown fox jumps", "El pingüino del año pasado", "¿Dónde está la biblioteca?"))
        for (w in listOf("quick", "brown", "pingüino", "año", "¿Dónde", "biblioteca?")) assertTrue("missing $w in $words", found(w, words))
    }
}
