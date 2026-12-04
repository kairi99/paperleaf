// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.Random

/**
 * Writes the golden data for Paperleaf Web (web/tests/goldens/quad.json): synthetic masks and the quad the
 * Kotlin code finds. Skipped unless WEB_GOLDENS_OUT (env or system property) names the output file.
 */
class WebGoldensTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private val size = 256
    private fun cv(x: Double, y: Double) = org.opencv.core.Point(x, y)

    private fun poly(vararg p: Pair<Double, Double>): Mat {
        val m = Mat.zeros(size, size, CvType.CV_8UC1)
        Imgproc.fillPoly(m, listOf(MatOfPoint(*p.map { cv(it.first, it.second) }.toTypedArray())), Scalar(255.0))
        return m
    }

    private fun rotated(cx: Double, cy: Double, w: Double, h: Double, deg: Double): Mat {
        val a = Math.toRadians(deg)
        val pts = listOf(-w to -h, w to -h, w to h, -w to h).map {
            (cx + it.first * Math.cos(a) - it.second * Math.sin(a)) to (cy + it.first * Math.sin(a) + it.second * Math.cos(a))
        }
        return poly(*pts.toTypedArray())
    }

    private fun noisy(m: Mat, seed: Long, flips: Int, holes: Int): Mat {
        val r = Random(seed)
        repeat(flips) { m.put(r.nextInt(size), r.nextInt(size), byteArrayOf(255.toByte())) }
        repeat(holes) { Imgproc.circle(m, cv(r.nextInt(size).toDouble(), r.nextInt(size).toDouble()), 2 + r.nextInt(3), Scalar(0.0), -1) }
        return m
    }

    private fun cases(): List<Pair<String, Mat>> {
        val r = Random(7)
        val c = mutableListOf<Pair<String, Mat>>()
        c += "rect" to poly(48.0 to 32.0, 208.0 to 32.0, 208.0 to 224.0, 48.0 to 224.0)
        c += "rectSmall" to poly(100.0 to 90.0, 160.0 to 90.0, 160.0 to 170.0, 100.0 to 170.0)
        c += "rectBig" to poly(6.0 to 6.0, 250.0 to 6.0, 250.0 to 250.0, 6.0 to 250.0)
        for (deg in listOf(8.0, 20.0, 37.0, -15.0)) c += "rot$deg" to rotated(128.0, 128.0, 70.0, 95.0, deg)
        for (i in 0 until 6) {
            fun j() = r.nextDouble() * 40 - 20
            c += "persp$i" to poly(50 + j() to 40 + j(), 205 + j() to 40 + j(), 205 + j() to 215 + j(), 50 + j() to 215 + j())
        }
        c += "trapezoid" to poly(80.0 to 40.0, 176.0 to 40.0, 230.0 to 220.0, 26.0 to 220.0)
        c += "noisy1" to noisy(poly(48.0 to 32.0, 208.0 to 40.0, 200.0 to 224.0, 56.0 to 216.0), 1, 150, 12)
        c += "noisy2" to noisy(rotated(128.0, 128.0, 80.0, 100.0, 12.0), 2, 300, 20)
        c += "empty" to Mat.zeros(size, size, CvType.CV_8UC1)
        c += "tiny" to poly(120.0 to 120.0, 130.0 to 120.0, 130.0 to 130.0, 120.0 to 130.0)
        c += "twoBlobs" to poly(30.0 to 30.0, 150.0 to 30.0, 150.0 to 200.0, 30.0 to 200.0).also {
            Imgproc.rectangle(it, cv(180.0, 150.0), cv(235.0, 235.0), Scalar(255.0), -1)
        }
        c += "twoEqual" to poly(20.0 to 40.0, 110.0 to 40.0, 110.0 to 200.0, 20.0 to 200.0).also {
            Imgproc.rectangle(it, cv(145.0, 40.0), cv(235.0, 200.0), Scalar(255.0), -1)
        }
        c += "circle" to Mat.zeros(size, size, CvType.CV_8UC1).also { Imgproc.circle(it, cv(128.0, 128.0), 80, Scalar(255.0), -1) }
        c += "lShape" to poly(40.0 to 40.0, 120.0 to 40.0, 120.0 to 140.0, 220.0 to 140.0, 220.0 to 220.0, 40.0 to 220.0)
        c += "touchesBorder" to poly(0.0 to 30.0, 255.0 to 30.0, 255.0 to 255.0, 0.0 to 255.0)
        return c
    }

    private fun runs(m: Mat): String {
        val b = ByteArray(size * size); m.get(0, 0, b)
        val out = mutableListOf<Int>(); var cur = false; var n = 0
        for (v in b) { val on = v.toInt() != 0; if (on != cur) { out += n; n = 0; cur = on }; n++ }
        out += n
        return out.joinToString(",")
    }

    @Test fun writeGoldens() {
        val out = System.getProperty("WEB_GOLDENS_OUT") ?: System.getenv("WEB_GOLDENS_OUT")
        assumeTrue(out != null)
        val origs = listOf(ImageSize(640, 480), ImageSize(1080, 1920), ImageSize(1500, 1500))
        val sb = StringBuilder("[\n")
        var k = 0
        for ((name, m) in cases()) for (mode in listOf(Mode.LIVE_ANALYSIS, Mode.CAPTURE)) {
            val orig = origs[k++ % origs.size]
            val mask = object : Mask {
                override val width = size
                override val height = size
                override fun toMat(): Mat = m.clone()
            }
            val q = detectDocumentQuad(mask, orig, mode)?.scaledTo(size, size, 1, 1)
            val quad = q?.let { listOf(it.topLeft, it.topRight, it.bottomRight, it.bottomLeft).joinToString(",", "[", "]") { p -> "${p.x},${p.y}" } } ?: "null"
            sb.append("""{"name":"$name","mode":"${mode.name}","origW":${orig.width.toInt()},"origH":${orig.height.toInt()},"size":$size,"runs":[${runs(m)}],"quad":$quad},""").append('\n')
        }
        sb.setLength(sb.length - 2); sb.append("\n]\n")
        File(out!!).writeText(sb.toString())
    }
}
