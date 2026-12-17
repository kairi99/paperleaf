// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.hypot

/**
 * Page-detection evaluation: runs the current pipeline on the generated scenes (tools/make_detection_set.py)
 * and writes build/detection-eval/report.json. Skipped when the set has not been generated.
 * Folders can be changed with DETECTION_SET / DETECTION_EVAL (env or system property).
 */
class DetectionEvalTest {
    init { nu.pattern.OpenCV.loadLocally() }

    /** Pipeline under test: the mask and the frame's luma, as the app hands them to the detector. */
    private fun detect(mask: Mat, width: Int, height: Int, mode: Mode, gray: Mat?): Quad? {
        val m = object : Mask {
            override val width = mask.cols()
            override val height = mask.rows()
            override fun toMat(): Mat = Mat().also { Imgproc.threshold(mask, it, 127.0, 255.0, Imgproc.THRESH_BINARY) }
            override fun toProbabilityMat(): Mat = mask.clone()
        }
        // Like DocumentDetector: the quad comes back in mask pixels, then is scaled to the frame
        // Like the app: the luma of the frame goes in with the mask
        return detectDocumentQuad(m, ImageSize(width, height), mode, gray)?.scaledTo(m.width.toDouble(), m.height.toDouble(), width.toDouble(), height.toDouble())
    }

    private class Scene(val name: String, val group: String, val width: Int, val height: Int, val truth: List<Point>)

    private class Result(val scene: Scene, val quad: Quad?, val errors: List<Double>?, val ms: Double)

    private fun loadScene(json: File): Scene {
        val text = json.readText()
        fun num(key: String) = Regex("\"$key\"\\s*:\\s*(\\d+)").find(text)!!.groupValues[1].toInt()
        val group = Regex("\"group\"\\s*:\\s*\"(\\w+)\"").find(text)!!.groupValues[1]
        val nums = Regex("\"truth\"\\s*:\\s*\\[([^\\]]*)]").find(text)!!.groupValues[1].split(",").map { it.trim().toDouble() }
        require(nums.size == 8) { "truth of ${json.name} must have 4 corners" }
        return Scene(json.nameWithoutExtension, group, num("width"), num("height"), (0 until 4).map { Point(nums[2 * it], nums[2 * it + 1]) })
    }

    /** The model output exactly as the app keeps it: 8-bit probabilities (the PNG holds round(p * 255)). */
    private fun loadMask(png: File): Mat {
        val gray = Imgcodecs.imread(png.path, Imgcodecs.IMREAD_GRAYSCALE)
        check(!gray.empty()) { "cannot read ${png.path}" }
        return gray
    }

    private fun modeFor(width: Int) = if (width <= 800) Mode.LIVE_ANALYSIS else Mode.CAPTURE
    private fun setting(name: String, default: String) = System.getenv(name) ?: System.getProperty(name) ?: default

    @Test fun evaluatesGeneratedScenes() {
        val setDir = File(setting("DETECTION_SET", "../build/detection-set"))
        val jsons = setDir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        assumeTrue("Detection set not generated: run `.venv/bin/python -I tools/make_detection_set.py` (see docs/detection-baseline.md)", jsons.isNotEmpty())

        val scenes = jsons.map { loadScene(it) }
        val masks = scenes.associate { it.name to loadMask(File(setDir, "${it.name}.mask.png")) }
        val grays = scenes.associate { it.name to Imgcodecs.imread(File(setDir, "${it.name}.jpg").path, Imgcodecs.IMREAD_GRAYSCALE) } // decoding is not timed
        repeat(5) { // warm-up so JIT and OpenCV start-up are not timed
            val s = scenes.first(); detect(masks.getValue(s.name), s.width, s.height, modeFor(s.width), grays.getValue(s.name))
        }
        val results = scenes.map { s ->
            val t0 = System.nanoTime()
            val quad = detect(masks.getValue(s.name), s.width, s.height, modeFor(s.width), grays.getValue(s.name))
            Result(s, quad, quad?.let { cornerErrors(s.truth, it) }, (System.nanoTime() - t0) / 1e6)
        }

        val out = File(setting("DETECTION_EVAL", "../build/detection-eval")).apply { mkdirs() }
        File(out, "report.json").writeText(report(results))
        println("Detection eval: ${results.size} scenes, report in ${File(out, "report.json").canonicalPath}")
        assertThat(results).isNotEmpty
    }

    @Test fun evalReportsKnownErrorOnSyntheticMask() {
        val mask = Mat.zeros(256, 256, CvType.CV_8UC1)
        Imgproc.rectangle(mask, org.opencv.core.Point(48.0, 32.0), org.opencv.core.Point(208.0, 224.0), Scalar(255.0), -1)
        val found = detect(mask, 640, 480, Mode.LIVE_ANALYSIS, null)!!
        // the rectangle's corners in a 640x480 frame, within the smoke test's 4 mask pixels
        assertThat(found.topLeft.x).isCloseTo(48 * 2.5, within(4 * 2.5))
        assertThat(found.bottomRight.y).isCloseTo(224 * 1.875, within(4 * 1.875))
        // truth = the detected quad moved by (3, 4), listed from another start corner: every corner is 5 px away
        val c = listOf(found.topLeft, found.topRight, found.bottomRight, found.bottomLeft)
        val truth = (0 until 4).map { c[(it + 2) % 4] }.map { Point(it.x + 3, it.y + 4) }
        assertThat(cornerErrors(truth, found)).allSatisfy { assertThat(it).isCloseTo(5.0, within(1e-9)) }
        assertThat(percentile(listOf(1.0, 2.0, 3.0, 4.0, 5.0), 0.95)).isCloseTo(4.8, within(1e-9))
    }

    @Test fun missNeverImprovesScore() {
        val penalty = 0.10 * hypot(640.0, 480.0)
        val bad = sceneValue(640, 480, listOf(500.0, 400.0, 300.0, 200.0))
        assertThat(bad).isCloseTo(penalty, within(1e-9)) // a wild detection is capped
        assertThat(sceneValue(640, 480, null)).isCloseTo(bad, within(1e-9)) // dropping it as a miss is no better
        assertThat(sceneValue(640, 480, listOf(30.0, 30.0, 30.0, 30.0))).isLessThan(bad) // a mild miss in position beats a miss
        assertThat(sceneValue(640, 480, listOf(2.0, 4.0, 3.0, 3.0))).isCloseTo(3.0, within(1e-9))
    }

    @Test fun cornerErrorsAcceptReversedWinding() {
        val q = Quad(Point(0.0, 0.0), Point(10.0, 0.0), Point(10.0, 10.0), Point(0.0, 10.0))
        val reversed = listOf(q.topLeft, q.bottomLeft, q.bottomRight, q.topRight)
        assertThat(cornerErrors(reversed, q)).allSatisfy { assertThat(it).isCloseTo(0.0, within(1e-9)) }
    }

    @Test fun noQuadIsAMissNotAnError() {
        val blank = Mat.zeros(256, 256, CvType.CV_8UC1)
        assertThat(detect(blank, 640, 480, Mode.LIVE_ANALYSIS, null)).isNull()
    }

    /** Per-corner distance (source pixels) under the best cyclic matching (either winding) of the detected corners to the truth. */
    private fun cornerErrors(truth: List<Point>, q: Quad): List<Double> {
        val d = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        return listOf(d, d.reversed()).flatMap { order ->
            (0 until 4).map { shift -> truth.indices.map { hypot(truth[it].x - order[(it + shift) % 4].x, truth[it].y - order[(it + shift) % 4].y) } }
        }.minBy { it.sum() }
    }

    /** Per-scene error that judges a change: mean corner error capped at 10% of the frame diagonal; a miss costs that cap. */
    private fun sceneValue(width: Int, height: Int, errors: List<Double>?): Double {
        val penalty = 0.10 * hypot(width.toDouble(), height.toDouble())
        return if (errors == null) penalty else minOf(errors.average(), penalty)
    }

    private fun percentile(v: List<Double>, p: Double): Double {
        val s = v.sorted()
        val pos = p * (s.size - 1)
        val lo = pos.toInt()
        return if (lo + 1 < s.size) s[lo] + (pos - lo) * (s[lo + 1] - s[lo]) else s[lo]
    }

    private fun stats(rs: List<Result>): String {
        val errs = rs.flatMap { it.errors.orEmpty() }
        val misses = rs.count { it.errors == null }
        fun f(x: Double) = "%.3f".format(java.util.Locale.ROOT, x)
        val mean = if (errs.isEmpty()) "null" else f(errs.average())
        val p95 = if (errs.isEmpty()) "null" else f(percentile(errs, 0.95))
        val values = rs.map { sceneValue(it.scene.width, it.scene.height, it.errors) }
        return """{"scenes": ${rs.size}, "score": ${f(values.average())}, "p95AllPx": ${f(percentile(values, 0.95))}, "missRate": ${f(misses.toDouble() / rs.size)}, "misses": $misses, "detectedMeanPx": $mean, "detectedP95Px": $p95, "meanMs": ${f(rs.map { it.ms }.average())}}"""
    }

    private fun report(results: List<Result>): String {
        val rows = mutableListOf<String>()
        for (mode in listOf(Mode.LIVE_ANALYSIS, Mode.CAPTURE)) {
            val inMode = results.filter { modeFor(it.scene.width) == mode }
            for ((group, rs) in inMode.groupBy { it.scene.group }.toSortedMap()) rows += "  \"${mode.name}/$group\": ${stats(rs)}"
            if (inMode.isNotEmpty()) rows += "  \"${mode.name}/all\": ${stats(inMode)}"
        }
        val per = results.joinToString(",\n") {
            val e = it.errors
            val q = it.quad?.let { q -> listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft).joinToString(",", "[", "]") { p -> "%.2f,%.2f".format(java.util.Locale.ROOT, p.x, p.y) } }
            "    {\"scene\": \"${it.scene.name}\", \"meanErrorPx\": ${if (e == null) "null" else "%.3f".format(java.util.Locale.ROOT, e.average())}, \"detected\": $q}"
        }
        return "{\n${rows.joinToString(",\n")},\n  \"perScene\": [\n$per\n  ]\n}\n"
    }
}
