// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.imaging.filters.applyFilter
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.Random

/**
 * Writes the filter goldens for Paperleaf Web (web/tests/goldens/filters/): 10 generated photos of a page, the quad
 * (relative, TL TR BR BL), and the Kotlin warp and the Enhance, B&W, Lighten, Eco and Greyscale results as PNG. The filters are applied to the warp.
 * Skipped unless WEB_GOLDENS_OUT (env or system property) is set; the files go to a `filters` folder next to it.
 */
class WebFilterGoldensTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private fun pt(x: Double, y: Double) = org.opencv.core.Point(x, y)

    // A flat sheet (480x640) with text, then put in perspective on a desk.
    private fun photo(i: Int, w: Int, h: Int): Pair<Mat, Quad> {
        val r = Random(100L + i)
        val sheet = Mat(640, 480, CvType.CV_8UC3, Scalar(238.0, 244.0, 247.0)) // BGR paper
        val cast = when (i) {
            1 -> Scalar(205.0, 235.0, 250.0)
            8 -> Scalar(250.0, 242.0, 225.0)
            else -> Scalar(240.0, 245.0, 248.0)
        }
        sheet.setTo(cast)
        val lines = if (i == 5) 36 else 22
        val scale = if (i == 5) 0.45 else 0.7
        val ink = if (i == 6) Scalar(150.0, 150.0, 150.0) else Scalar(40.0, 40.0, 40.0)
        val words = listOf("alpha", "beta", "gamma", "delta", "lorem", "ipsum", "scan", "leaf")
        for (n in 0 until lines) {
            val t = (0 until 4).joinToString(" ") { words[r.nextInt(words.size)] }
            Imgproc.putText(sheet, t, pt(30.0, 40.0 + n * (if (i == 5) 16.0 else 26.0)), Imgproc.FONT_HERSHEY_SIMPLEX, scale, ink, 1, Imgproc.LINE_AA)
        }
        if (i == 3) {
            Imgproc.circle(sheet, pt(380.0, 120.0), 50, Scalar(40.0, 40.0, 200.0), -1)
            Imgproc.putText(sheet, "STAMP", pt(60.0, 560.0), Imgproc.FONT_HERSHEY_SIMPLEX, 1.6, Scalar(200.0, 80.0, 30.0), 3, Imgproc.LINE_AA)
        }
        if (i == 4) {
            Imgproc.rectangle(sheet, pt(40.0, 300.0), pt(440.0, 480.0), Scalar(30.0, 30.0, 30.0), -1)
            Imgproc.putText(sheet, "white on black", pt(70.0, 400.0), Imgproc.FONT_HERSHEY_SIMPLEX, 1.1, Scalar(245.0, 245.0, 245.0), 2, Imgproc.LINE_AA)
        }
        if (i == 9) {
            for (y in 250 until 500) for (x in 60 until 420) {
                sheet.put(y, x, byteArrayOf((60 + x / 3).toByte(), (200 - y / 4).toByte(), (90 + (x + y) / 8).toByte()))
            }
        }
        if (i == 2 || i == 7) { // shadow gradient (and for 7 also noise)
            val f = Mat(); sheet.convertTo(f, CvType.CV_32FC3)
            val g = ByteArray(1)
            val row = FloatArray(480 * 3)
            for (y in 0 until 640) {
                f.get(y, 0, row)
                for (x in 0 until 480) {
                    val k = if (i == 2) 0.55f + 0.45f * (x / 480f) else 1f
                    val nz = if (i == 7) (r.nextGaussian() * 4).toFloat() else 0f
                    for (c in 0 until 3) row[x * 3 + c] = row[x * 3 + c] * k + nz
                }
                f.put(y, 0, row)
            }
            f.convertTo(sheet, CvType.CV_8UC3)
            f.release()
        }
        val bg = Mat(h, w, CvType.CV_8UC3, Scalar(60.0 + i * 8, 90.0, 110.0))
        val j = { r.nextDouble() * 30 - 15 }
        val dst = listOf(
            pt(w * 0.18 + j(), h * 0.10 + j()), pt(w * 0.80 + j(), h * 0.12 + j()),
            pt(w * 0.86 + j(), h * 0.90 + j()), pt(w * 0.12 + j(), h * 0.88 + j()),
        )
        val src = listOf(pt(0.0, 0.0), pt(480.0, 0.0), pt(480.0, 640.0), pt(0.0, 640.0))
        val m = Imgproc.getPerspectiveTransform(MatOfPoint2f(*src.toTypedArray()), MatOfPoint2f(*dst.toTypedArray()))
        val warped = Mat(); Imgproc.warpPerspective(sheet, warped, m, Size(w.toDouble(), h.toDouble()))
        val mask = Mat.zeros(h, w, CvType.CV_8UC1)
        Imgproc.fillConvexPoly(mask, MatOfPoint(*dst.toTypedArray()), Scalar(255.0))
        warped.copyTo(bg, mask)
        val q = Quad(Point(dst[0].x, dst[0].y), Point(dst[1].x, dst[1].y), Point(dst[2].x, dst[2].y), Point(dst[3].x, dst[3].y))
        return bg to q
    }

    private fun png(f: File, m: Mat) {
        check(Imgcodecs.imwrite(f.path, m, MatOfInt(Imgcodecs.IMWRITE_PNG_COMPRESSION, 9)))
    }

    @Test fun writeFilterGoldens() {
        val out = System.getProperty("WEB_GOLDENS_OUT") ?: System.getenv("WEB_GOLDENS_OUT")
        assumeTrue(out != null)
        val dir = File(File(out!!).absoluteFile.parentFile, "filters").also { it.mkdirs() }
        val sb = StringBuilder("[\n")
        for (i in 0 until 10) {
            val (w, h) = if (i == 5) 641 to 479 else 640 to 480
            val (img, q) = photo(i, w, h)
            val warp = extractDocument(img, q, 0, Long.MAX_VALUE, { it }, null)
            val enh = applyFilter(warp, PageFilter.ENHANCE)
            val bw = applyFilter(warp, PageFilter.BW)
            val others = mapOf("lighten" to PageFilter.LIGHTEN, "eco" to PageFilter.ECO, "greyscale" to PageFilter.GREYSCALE)
                .mapValues { applyFilter(warp, it.value) }
            others.forEach { (name, m) -> png(File(dir, "$name$i.png"), m) }
            png(File(dir, "in$i.png"), img); png(File(dir, "warp$i.png"), warp)
            png(File(dir, "enhance$i.png"), enh); png(File(dir, "bw$i.png"), bw)
            val c = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft).joinToString(",") { p -> "${p.x / w},${p.y / h}" }
            sb.append("""{"i":$i,"quad":[$c],"warpW":${warp.cols()},"warpH":${warp.rows()}},""").append('\n')
        }
        sb.setLength(sb.length - 2); sb.append("\n]\n")
        File(dir, "quads.json").writeText(sb.toString())
    }
}
