// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Random
import java.util.zip.GZIPOutputStream

/**
 * Writes the golden data for Paperleaf Web (web/tests/goldens/quad.json): the model's soft probability maps (and, for
 * the refinement cases, the frame's grey image) in, the quad `detectDocumentQuad` finds out, in mask pixels, LIVE and
 * CAPTURE. The TypeScript port must give the same quads (web/tests/quad.test.ts). Skipped unless WEB_GOLDENS_OUT
 * (env or system property) names the output file.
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

    private fun gz(b: ByteArray): String {
        val o = ByteArrayOutputStream()
        GZIPOutputStream(o).use { it.write(b) }
        return Base64.getEncoder().encodeToString(o.toByteArray())
    }

    private fun bytes(m: Mat): ByteArray = ByteArray(m.rows() * m.cols()).also { m.get(0, 0, it) }

    /** The binary case as the model's soft output: a blurred edge (sigma [sigma] mask px; 0 keeps it hard). */
    private fun softOf(m: Mat, sigma: Double): Mat {
        if (sigma == 0.0) return m.clone()
        return Mat().also { Imgproc.GaussianBlur(m, it, Size(0.0, 0.0), sigma) }
    }

    /** Anti-aliased polygon fill with sub-pixel vertices (3 fractional bits). */
    private fun fillAA(m: Mat, p: List<org.opencv.core.Point>, value: Double) =
        Imgproc.fillPoly(m, listOf(MatOfPoint(*p.map { cvp(Math.round(it.x * 8).toDouble(), Math.round(it.y * 8).toDouble()) }.toTypedArray())), Scalar(value), Imgproc.LINE_AA, 3, cvp(0.0, 0.0))

    private fun cvp(x: Double, y: Double) = org.opencv.core.Point(x, y)

    private class Scene(val name: String, val mode: Mode, val orig: ImageSize, val soft: Mat, val gray: Mat?)

    /**
     * A frame of [gw] x [gh] grey pixels: a page [page] (relative corners TL, TR, BR, BL; may leave the frame) on [bg], with
     * the usual distractors, and the model's soft mask of the same page moved [maskInward] mask px inward on every side
     * (negative: outward), clipped by the frame like the model sees it.
     */
    private fun scene(
        name: String, mode: Mode, orig: ImageSize, gw: Int, gh: Int, page: List<Pair<Double, Double>>, maskInward: Double,
        bg: Double = 80.0, paper: Double = 235.0, ruled: Boolean = false, tableEdge: Double = 0.0, flat: Boolean = false,
    ): Scene {
        val gray = Mat(gh, gw, CvType.CV_8UC1, Scalar(if (flat) 140.0 else bg))
        if (!flat) {
            val px = page.map { cvp(it.first * gw, it.second * gh) }
            if (tableEdge > 0) {
                // a stronger edge of the table, [tableEdge] frame px outside the paper (the table beside the paper is lighter)
                val out = grow(px, tableEdge)
                fillAA(gray, out, 222.0)
            }
            fillAA(gray, px, paper)
            if (ruled) {
                val c = grow(px, -6.0 * gw / 640)
                for (i in 0 until 4) Imgproc.line(gray, c[i], c[(i + 1) % 4], Scalar(50.0), 2, Imgproc.LINE_AA)
                for (k in 1..9) {
                    val y = (0.15 + k * 0.07) * gh
                    Imgproc.line(gray, cvp(0.2 * gw, y), cvp(0.7 * gw, y - 0.02 * gh), Scalar(50.0), 1, Imgproc.LINE_AA)
                }
            }
            Imgproc.GaussianBlur(gray, gray, Size(0.0, 0.0), 0.7 * gw / 640.0)
        }
        // the mask: the same page seen at 256 x 256, moved inward, then blurred like a model output
        val mp = grow(page.map { cvp(it.first * size, it.second * size) }, -maskInward)
        val hard = Mat.zeros(size, size, CvType.CV_8UC1)
        fillAA(hard, mp, 255.0)
        return Scene(name, mode, orig, softOf(hard, 1.2), gray)
    }

    /** The polygon with every side moved [d] px outward (negative: inward); corners in order around it. */
    private fun grow(p: List<org.opencv.core.Point>, d: Double): List<org.opencv.core.Point> {
        val cx = p.map { it.x }.average(); val cy = p.map { it.y }.average()
        val lines = p.indices.map { i ->
            val a = p[i]; val b = p[(i + 1) % p.size]
            val l = Math.hypot(b.x - a.x, b.y - a.y)
            var nx = -(b.y - a.y) / l; var ny = (b.x - a.x) / l
            if (nx * ((a.x + b.x) / 2 - cx) + ny * ((a.y + b.y) / 2 - cy) < 0) { nx = -nx; ny = -ny }
            doubleArrayOf(a.x + nx * d, a.y + ny * d, (b.x - a.x) / l, (b.y - a.y) / l)
        }
        return p.indices.map { i ->
            val l1 = lines[(i + p.size - 1) % p.size]; val l2 = lines[i]
            val det = l1[2] * l2[3] - l1[3] * l2[2]
            val t = ((l2[0] - l1[0]) * l2[3] - (l2[1] - l1[1]) * l2[2]) / det
            cvp(l1[0] + t * l1[2], l1[1] + t * l1[3])
        }
    }

    private fun sceneCases(): List<Scene> {
        val tilt = listOf(0.16 to 0.17, 0.82 to 0.14, 0.83 to 0.84, 0.15 to 0.86)
        val live = ImageSize(640, 480)
        val big = ImageSize(4000, 3000)
        val out = mutableListOf<Scene>()
        out += scene("refineLive", Mode.LIVE_ANALYSIS, live, 640, 480, tilt, 2.0)
        out += scene("refineLiveOutward", Mode.LIVE_ANALYSIS, live, 640, 480, tilt, -1.5)
        out += scene("refineLiveRuled", Mode.LIVE_ANALYSIS, live, 640, 480, tilt, 1.5, ruled = true)
        out += scene("refineLiveTableEdge", Mode.LIVE_ANALYSIS, live, 640, 480, tilt, -1.0, bg = 60.0, tableEdge = 6.0)
        out += scene("refineLiveLowContrast", Mode.LIVE_ANALYSIS, live, 640, 480, tilt, 1.0, bg = 205.0, paper = 235.0)
        out += scene("refineLivePortrait", Mode.LIVE_ANALYSIS, ImageSize(1080, 1920), 270, 480, listOf(0.2 to 0.14, 0.8 to 0.14, 0.8 to 0.86, 0.2 to 0.86), 2.0)
        out += scene("refineCapture", Mode.CAPTURE, big, 1200, 900, tilt, 2.5)
        out += scene("refineCaptureRuled", Mode.CAPTURE, big, 1200, 900, tilt, 1.0, ruled = true)
        out += scene("noEdgeKeepsMask", Mode.LIVE_ANALYSIS, live, 640, 480, tilt, 0.0, flat = true)
        // a page that leaves the frame on the right (three sides of its own), and one on the bottom
        out += scene("edgeRightLive", Mode.LIVE_ANALYSIS, live, 640, 480, listOf(0.2 to 0.15, 1.3 to 0.15, 1.3 to 0.8, 0.2 to 0.8), 1.5)
        out += scene("edgeRightCapture", Mode.CAPTURE, big, 1200, 900, listOf(0.2 to 0.15, 1.3 to 0.15, 1.3 to 0.8, 0.2 to 0.8), 1.5)
        out += scene("edgeBottomLive", Mode.LIVE_ANALYSIS, live, 640, 480, listOf(0.15 to 0.12, 0.85 to 0.1, 0.9 to 1.25, 0.12 to 1.25), 1.0)
        out += scene("edgeTouchingExactly", Mode.LIVE_ANALYSIS, live, 640, 480, listOf(0.0 to 0.1, 0.85 to 0.1, 0.85 to 0.9, 0.0 to 0.9), 0.0)
        // FrameEdgeTest.blobAtBorderGetsNoOutline: a hand-like blob touching the right border is not a page (no quad)
        val blob = Mat(size, size, CvType.CV_8UC1, Scalar(0.0))
        Imgproc.ellipse(blob, cvp(240.0, 120.0), Size(60.0, 45.0), 20.0, 0.0, 360.0, Scalar(255.0), -1)
        for (k in 0 until 5) Imgproc.ellipse(blob, cvp(200.0 - 8 * k, 70.0 + 22 * k), Size(14.0, 8.0), 30.0 * k, 0.0, 360.0, Scalar(255.0), -1)
        Imgproc.GaussianBlur(blob, blob, Size(0.0, 0.0), 1.5)
        val desk = Mat(480, 640, CvType.CV_8UC1, Scalar(80.0))
        Imgproc.rectangle(desk, cvp(100.0, 100.0), cvp(700.0, 300.0), Scalar(235.0), -1)
        Imgproc.GaussianBlur(desk, desk, Size(0.0, 0.0), 0.7)
        out += Scene("blobAtBorder", Mode.LIVE_ANALYSIS, live, blob, desk)
        return out
    }

    @Test fun writeGoldens() {
        val out = System.getProperty("WEB_GOLDENS_OUT") ?: System.getenv("WEB_GOLDENS_OUT")
        assumeTrue(out != null)
        val origs = listOf(ImageSize(640, 480), ImageSize(1080, 1920), ImageSize(1500, 1500))
        val softs = StringBuilder(); val grays = StringBuilder(); val entries = StringBuilder()
        fun entry(name: String, mode: Mode, orig: ImageSize, soft: Mat, gray: Mat?, grayName: String?) {
            val mask = object : Mask {
                override val width = size
                override val height = size
                override fun toMat(): Mat = Mat().also { Imgproc.threshold(soft, it, 127.0, 255.0, Imgproc.THRESH_BINARY) } // p >= 0.5
                override fun toProbabilityMat(): Mat = soft.clone()
            }
            val q = detectDocumentQuad(mask, orig, mode, gray)
            val quad = q?.let { listOf(it.topLeft, it.topRight, it.bottomRight, it.bottomLeft).joinToString(",", "[", "]") { p -> "${p.x},${p.y}" } } ?: "null"
            entries.append("""{"name":"$name","mode":"${mode.name}","origW":${orig.width.toInt()},"origH":${orig.height.toInt()},"soft":"$name","gray":${grayName?.let { "\"$it\"" } ?: "null"},"quad":$quad},""").append('\n')
        }
        var k = 0
        // masks only (the web's own tests have no frame image): hard edges and blurred ones, LIVE and CAPTURE
        for ((name, m) in cases()) {
            val soft = softOf(m, if (k % 3 == 0) 0.0 else 1.2)
            softs.append(""""$name":"${gz(bytes(soft))}",""").append('\n')
            for (mode in listOf(Mode.LIVE_ANALYSIS, Mode.CAPTURE)) entry(name, mode, origs[k++ % origs.size], soft, null, null)
        }
        // frames with a page: the refinement against the image
        for (s in sceneCases()) {
            softs.append(""""${s.name}":"${gz(bytes(s.soft))}",""").append('\n')
            grays.append(""""${s.name}":{"w":${s.gray!!.cols()},"h":${s.gray.rows()},"d":"${gz(bytes(s.gray))}"},""").append('\n')
            entry(s.name, s.mode, s.orig, s.soft, s.gray, s.name)
            // the same scene without the image: only the mask and sub-pixel stages
            entry(s.name, s.mode, s.orig, s.soft, null, null)
        }
        fun trim(b: StringBuilder) = b.setLength(b.length - 2)
        trim(softs); trim(grays); trim(entries)
        File(out!!).writeText("{\n\"size\":$size,\n\"softs\":{\n$softs\n},\n\"grays\":{\n$grays\n},\n\"entries\":[\n$entries\n]\n}\n")
    }
}
