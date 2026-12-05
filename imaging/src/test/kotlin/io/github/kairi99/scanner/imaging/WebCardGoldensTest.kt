// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import io.github.kairi99.scanner.imaging.render.PaperSize
import io.github.kairi99.scanner.imaging.render.composeCard
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File

/**
 * Writes the ID-card goldens for Paperleaf Web (web/tests/goldens/cards/): 3 synthetic front/back pairs (already
 * straightened sides) and the Kotlin composeCard result for each, as PNG, plus cards.json. Skipped unless
 * WEB_GOLDENS_OUT (env or system property) is set; the files go to a `cards` folder next to it.
 */
class WebCardGoldensTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private fun side(w: Int, h: Int, base: Scalar, label: String): Mat {
        val m = Mat(h, w, CvType.CV_8UC3, base)
        Imgproc.rectangle(m, org.opencv.core.Point(w * 0.05, h * 0.08), org.opencv.core.Point(w * 0.35, h * 0.55), Scalar(120.0, 90.0, 60.0), -1)
        for (n in 0 until 5) Imgproc.putText(m, "$label line $n", org.opencv.core.Point(w * 0.40, h * (0.2 + n * 0.14)), Imgproc.FONT_HERSHEY_SIMPLEX, h / 420.0, Scalar(30.0, 30.0, 30.0), 2, Imgproc.LINE_AA)
        Imgproc.rectangle(m, org.opencv.core.Point(1.0, 1.0), org.opencv.core.Point(w - 2.0, h - 2.0), Scalar(60.0, 60.0, 200.0), 3)
        return m
    }

    private fun png(f: File, m: Mat) = check(Imgcodecs.imwrite(f.path, m, MatOfInt(Imgcodecs.IMWRITE_PNG_COMPRESSION, 9)))

    @Test fun writeCardGoldens() {
        val out = System.getProperty("WEB_GOLDENS_OUT") ?: System.getenv("WEB_GOLDENS_OUT")
        assumeTrue(out != null)
        val dir = File(File(out!!).absoluteFile.parentFile, "cards").also { it.mkdirs() }
        // (front w, h), (back w, h) or null, paper, max long side
        class Case(val fw: Int, val fh: Int, val bw: Int?, val bh: Int?, val paper: PaperSize, val max: Int)
        val cases = listOf(
            Case(856, 540, 856, 540, PaperSize.A4, 3000), // both smaller than their boxes' scale: enlarged
            Case(1200, 900, 400, 600, PaperSize.LETTER, 1600), // odd proportions, preview size
            Case(3000, 1900, null, null, PaperSize.A4, 3000), // front only, big: shrunk
        )
        val sb = StringBuilder("[\n")
        cases.forEachIndexed { i, c ->
            val front = side(c.fw, c.fh, Scalar(235.0, 240.0, 245.0), "front$i")
            val back = if (c.bw != null) side(c.bw, c.bh!!, Scalar(225.0, 235.0, 215.0), "back$i") else null
            val comp = composeCard(front, back, c.max, c.paper)
            png(File(dir, "front$i.png"), front); if (back != null) png(File(dir, "back$i.png"), back)
            png(File(dir, "out$i.png"), comp)
            sb.append("""{"i":$i,"paper":"${c.paper.name.lowercase()}","max":${c.max},"back":${back != null},"w":${comp.cols()},"h":${comp.rows()}},""").append('\n')
        }
        sb.setLength(sb.length - 2); sb.append("\n]\n")
        File(dir, "cards.json").writeText(sb.toString())
    }
}
