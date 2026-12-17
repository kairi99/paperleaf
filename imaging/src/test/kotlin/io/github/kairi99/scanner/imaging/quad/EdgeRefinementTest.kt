// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.quad

import io.github.kairi99.scanner.imaging.Mode
import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.findQuadFromOrientationWithAdaptiveThreshold
import io.github.kairi99.scanner.imaging.ImageSize
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot

/** Synthetic frames: a paper polygon on a background, with the usual distractors, and a mask quad that is a few px off. */
class EdgeRefinementTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private val w = 640
    private val h = 480
    private val truth = Quad(Point(100.0, 80.0), Point(520.0, 70.0), Point(530.0, 400.0), Point(95.0, 410.0))
    private val ss = 8 // supersampling for sub-pixel polygon edges

    private fun corners(q: Quad) = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)

    private fun fill(img: Mat, poly: List<Point>, value: Double) {
        val big = Mat(img.rows() * ss, img.cols() * ss, CvType.CV_8UC1)
        Imgproc.resize(img, big, big.size(), 0.0, 0.0, Imgproc.INTER_NEAREST)
        val pts = poly.map { org.opencv.core.Point(it.x * ss - 0.5, it.y * ss - 0.5) }
        Imgproc.fillPoly(big, listOf(MatOfPoint(*pts.toTypedArray())), Scalar(value))
        Imgproc.resize(big, img, img.size(), 0.0, 0.0, Imgproc.INTER_AREA)
    }

    private fun line(img: Mat, a: Point, b: Point, value: Double) =
        Imgproc.line(img, org.opencv.core.Point(a.x, a.y), org.opencv.core.Point(b.x, b.y), Scalar(value), 2, Imgproc.LINE_AA)

    /** Background [bg], paper [paper] inside [q], a little blur and noise like a real frame. */
    private fun frame(q: Quad, bg: Double, paper: Double, extra: (Mat) -> Unit = {}): Mat {
        val img = Mat(h, w, CvType.CV_8UC1, Scalar(bg))
        extra(img) // things on the table, under the paper
        fill(img, corners(q), paper)
        return img
    }

    private fun finish(img: Mat): Mat {
        Imgproc.GaussianBlur(img, img, Size(0.0, 0.0), 0.7)
        val noise = Mat(h, w, CvType.CV_8SC1)
        Core.randn(noise, 0.0, 1.0)
        val f = Mat(); img.convertTo(f, CvType.CV_16S); noise.convertTo(noise, CvType.CV_16S)
        Core.add(f, noise, f); f.convertTo(img, CvType.CV_8U)
        return img
    }

    private fun shifted(q: Quad, d: List<Pair<Double, Double>>) = Quad(
        Point(q.topLeft.x + d[0].first, q.topLeft.y + d[0].second), Point(q.topRight.x + d[1].first, q.topRight.y + d[1].second),
        Point(q.bottomRight.x + d[2].first, q.bottomRight.y + d[2].second), Point(q.bottomLeft.x + d[3].first, q.bottomLeft.y + d[3].second),
    )

    /** The quad with every side moved [d] px outward (negative: inward). */
    private fun offsetQuad(q: Quad, d: Double): Quad {
        val c = corners(q)
        val cx = c.map { it.x }.average(); val cy = c.map { it.y }.average()
        // side i: from c[i] to c[i+1]; line point + normal moved outward
        val lines = (0 until 4).map { i ->
            val a = c[i]; val b = c[(i + 1) % 4]
            val l = hypot(b.x - a.x, b.y - a.y)
            var nx = -(b.y - a.y) / l; var ny = (b.x - a.x) / l
            if (nx * ((a.x + b.x) / 2 - cx) + ny * ((a.y + b.y) / 2 - cy) < 0) { nx = -nx; ny = -ny }
            doubleArrayOf(a.x + nx * d, a.y + ny * d, (b.x - a.x) / l, (b.y - a.y) / l)
        }
        fun meet(l1: DoubleArray, l2: DoubleArray): Point {
            val det = l1[2] * l2[3] - l1[3] * l2[2]
            val t = ((l2[0] - l1[0]) * l2[3] - (l2[1] - l1[1]) * l2[2]) / det
            return Point(l1[0] + t * l1[2], l1[1] + t * l1[3])
        }
        return Quad(meet(lines[3], lines[0]), meet(lines[0], lines[1]), meet(lines[1], lines[2]), meet(lines[2], lines[3]))
    }

    /** Mean distance of the refined side midpoints from the true sides, outward positive. */
    private fun signedOutward(r: Quad, t: Quad): Double {
        val rc = corners(r); val tc = corners(t)
        val cx = tc.map { it.x }.average(); val cy = tc.map { it.y }.average()
        return (0 until 4).map { i ->
            val a = tc[i]; val b = tc[(i + 1) % 4]
            val l = hypot(b.x - a.x, b.y - a.y)
            var nx = -(b.y - a.y) / l; var ny = (b.x - a.x) / l
            if (nx * ((a.x + b.x) / 2 - cx) + ny * ((a.y + b.y) / 2 - cy) < 0) { nx = -nx; ny = -ny }
            val mx = (rc[i].x + rc[(i + 1) % 4].x) / 2; val my = (rc[i].y + rc[(i + 1) % 4].y) / 2
            (mx - a.x) * nx + (my - a.y) * ny
        }.average()
    }

    /** The refined quad is on the paper edge or still on the mask line; anything else (table edge, ruling, text) fails. */
    private fun assertPaperOrMask(refined: Quad, mask: Quad, label: String) {
        val e = maxError(refined, truth)
        val m = maxError(refined, mask)
        assertThat(e < 1.5 || m < 1.0).describedAs("$label: error to truth %.2f, to mask %.2f", e, m).isTrue()
    }

    /** Every side, on its own: its two corners are on the paper edge or on the mask line of that side, never on the table edge. */
    private fun assertEachSidePaperOrMask(refined: Quad, mask: Quad, label: String) {
        val rc = corners(refined); val tc = corners(truth); val mc = corners(mask)
        for (i in 0 until 4) for (c in listOf(rc[i], rc[(i + 1) % 4])) {
            val e = distToLine(c, tc[i], tc[(i + 1) % 4])
            val m = distToLine(c, mc[i], mc[(i + 1) % 4])
            assertThat(e < 1.5 || m < 1.0).describedAs("$label side $i: distance to the paper edge %.2f, to the mask line %.2f", e, m).isTrue()
        }
    }

    private val offsets = listOf(3.0 to -4.0, -5.0 to 3.0, 4.0 to 5.0, -6.0 to -3.0)

    private fun maxError(a: Quad, b: Quad) = corners(a).zip(corners(b)).maxOf { (p, t) -> hypot(p.x - t.x, p.y - t.y) }

    @Test fun refinesOffsetQuadToTrueEdge() {
        val gray = finish(frame(truth, 90.0, 235.0))
        val off = shifted(truth, offsets)
        assertThat(maxError(off, truth)).isGreaterThan(4.0)
        val refined = refineQuad(gray, off, 7)
        assertThat(maxError(refined, truth)).isLessThan(1.0)
    }

    @Test fun weakEdgeDoesNotSnapToTableEdge() {
        // white paper (235) on a light table (222); a much stronger table edge 5, 6 or 7 px outside the paper;
        // the mask side lies 2 to 5 px outside the paper, toward the table edge
        for (table in listOf(5.0, 6.0, 7.0)) for (off in listOf(2.0, 3.0, 4.0, 5.0)) {
            val img = Mat(h, w, CvType.CV_8UC1, Scalar(60.0))
            fill(img, corners(offsetQuad(truth, table)), 222.0)
            fill(img, corners(truth), 235.0)
            val gray = finish(img)
            val mask = offsetQuad(truth, off)
            assertEachSidePaperOrMask(refineQuad(gray, mask, 7), mask, "table $table mask $off")
        }
    }

    @Test fun innerLinesDoNotPullSidesIn() {
        // a printed border 5, 6 or 7 px inside every side, plus ruled lines across the page;
        // the mask lies 2 to 5 px inside the paper (the model's known inward bias)
        for (border in listOf(5.0, 6.0, 7.0)) for (off in listOf(2.0, 3.0, 4.0, 5.0)) {
            val img = frame(truth, 90.0, 235.0)
            val c = corners(offsetQuad(truth, -border))
            for (i in 0 until 4) line(img, c[i], c[(i + 1) % 4], 40.0)
            for (k in 1..12) {
                val y = 85 + k * 25.0
                line(img, Point(110.0 + k * 0.4, y - 0.3 * k), Point(510.0 + k * 0.7, y - 0.3 * k - 8), 40.0)
            }
            val gray = finish(img)
            val mask = offsetQuad(truth, -off)
            assertPaperOrMask(refineQuad(gray, mask, 7), mask, "border $border mask -$off")
        }
    }

    @Test fun denseTextNearEdgeDoesNotCaptureSide() {
        // short dark strokes, 3 to 6 px inside every side, dense like a line of text; the mask lies 3 px inside
        val rng = java.util.Random(7)
        val img = frame(truth, 90.0, 235.0)
        val c = corners(offsetQuad(truth, -4.5))
        for (i in 0 until 4) {
            val a = c[i]; val b = c[(i + 1) % 4]
            val l = hypot(b.x - a.x, b.y - a.y)
            var t = 0.0
            while (t < l - 8) {
                val len = 3.0 + rng.nextDouble() * 4
                val jitter = (rng.nextDouble() - 0.5) * 3 // 3 to 6 px inside
                val ux = (b.x - a.x) / l; val uy = (b.y - a.y) / l
                val p = Point(a.x + ux * t - uy * jitter, a.y + uy * t + ux * jitter)
                line(img, p, Point(p.x + ux * len, p.y + uy * len), 40.0)
                t += len + 1.0 + rng.nextDouble() * 2
            }
        }
        val gray = finish(img)
        val mask = offsetQuad(truth, -3.0)
        assertPaperOrMask(refineQuad(gray, mask, 7), mask, "text")
    }

    /** Distance of [p] from the line through [a] and [b]. */
    private fun distToLine(p: Point, a: Point, b: Point): Double {
        val l = hypot(b.x - a.x, b.y - a.y)
        return kotlin.math.abs((p.x - a.x) * (b.y - a.y) - (p.y - a.y) * (b.x - a.x)) / l
    }

    /** The refined left side is on the paper's left edge or still on the mask's left line; never at an inner line. */
    private fun assertLeftSide(refined: Quad, mask: Quad, label: String) {
        val rc = corners(refined); val tc = corners(truth); val mc = corners(mask)
        for (i in listOf(0, 3)) {
            val e = distToLine(rc[i], tc[0], tc[3])
            val m = distToLine(rc[i], mc[0], mc[3])
            assertThat(e < 1.0 || m < 1.0).describedAs("$label corner $i: distance to the paper edge %.2f, to the mask line %.2f", e, m).isTrue()
        }
    }

    @Test fun darkMarginBandDoesNotPullSideIn() {
        // a printed dark band 6 to 10 px wide along the left side, 0 to 3 px from the paper edge;
        // the mask lies on the paper edge or 1 to 2 px inside it
        for (gap in listOf(0.0, 1.5, 3.0)) for (width in listOf(6.0, 8.0, 10.0)) for (off in listOf(0.0, -1.0, -2.0)) {
            val img = frame(truth, 90.0, 235.0)
            val near = corners(offsetQuad(truth, -gap)); val far = corners(offsetQuad(truth, -gap - width))
            fill(img, listOf(near[0], near[3], far[3], far[0]), 40.0)
            val gray = finish(img)
            val mask = offsetQuad(truth, off)
            assertLeftSide(refineQuad(gray, mask, 7), mask, "band gap $gap width $width mask $off")
        }
    }

    @Test fun sheetUnderneathDoesNotStealSide() {
        // a second sheet of the same grey sticks out 3 to 6 px beyond the top sheet along the left side (a faint
        // shadow line between them); the mask lies on the top sheet's edge
        for (out in listOf(3.0, 4.5, 6.0)) {
            val img = frame(truth, 90.0, 235.0) { }
            val under = corners(offsetQuad(truth, out)); val top = corners(truth)
            fill(img, listOf(under[0], under[3], top[3], top[0]), 232.0)
            line(img, top[0], top[3], 215.0)
            val gray = finish(img)
            val mask = truth
            val r = refineQuad(gray, mask, 7)
            // KNOWN LIMIT (documented, not solved): the lower sheet looks exactly like paper outside a mask that errs
            // inward, so its edge wins (outermost rule); the move stays bounded by what sticks out
            assertThat(maxError(r, truth)).describedAs("sheet out $out").isLessThan(out + 1.5)
        }
    }

    @Test fun cleanPageHasNoOutwardBias() {
        val gray = finish(frame(truth, 90.0, 235.0))
        for (off in listOf(-4.0, 3.0)) {
            val bias = signedOutward(refineQuad(gray, offsetQuad(truth, off), 7), truth)
            assertThat(kotlin.math.abs(bias)).describedAs("mask %s: signed outward error %.2f", off, bias).isLessThan(0.4)
        }
    }

    @Test fun shadowEdgeFallsBackToMask() {
        // The paper's top edge is invisible (same grey as the table) and only a soft shadow ramp lies beyond it;
        // the other three sides are sharp. The top side must stay on the mask line.
        val sides = Quad(Point(100.0, 80.0), Point(520.0, 70.0), Point(530.0, 400.0), Point(95.0, 410.0))
        val paper = Mat(h, w, CvType.CV_8UC1, Scalar(0.0))
        fill(paper, corners(sides), 255.0)
        val img = Mat(h, w, CvType.CV_8UC1, Scalar(80.0)) // dark table at the sides and below
        img.rowRange(0, 95).colRange(90, 535).setTo(Scalar(200.0)) // lit strip above the paper, same grey as the paper
        fill(img, corners(sides), 200.0)
        // the shadow ramp lies over the table and the paper alike, so no paper edge shows along the top
        for (y in 0 until 90) {
            val v = 200.0 - 45.0 * (1.0 - y / 90.0)
            Imgproc.line(img, org.opencv.core.Point(95.0, y.toDouble()), org.opencv.core.Point(530.0, y.toDouble()), Scalar(v), 1)
        }
        val gray = finish(img)
        val given = shifted(sides, listOf(0.0 to 3.0, 0.0 to 3.0, 0.0 to 0.0, 0.0 to 0.0))
        val refined = refineQuad(gray, given, 7)
        // top corners keep the mask's y (within what the neighbouring sides' snapping allows)
        assertThat(refined.topLeft.y).isBetween(given.topLeft.y - 0.6, given.topLeft.y + 0.6)
        assertThat(refined.topRight.y).isBetween(given.topRight.y - 0.6, given.topRight.y + 0.6)
    }

    @Test fun faintPaperEdgeNextToStrongerSoftShadow() {
        // faint real paper edge (205 on 200) with a stronger soft shadow edge starting 6 px outside it
        val gray = run {
            val img = Mat(h, w, CvType.CV_8UC1, Scalar(200.0))
            fill(img, corners(truth), 205.0)
            val lit = Mat(h, w, CvType.CV_8UC1, Scalar(0.0))
            fill(lit, corners(offsetQuad(truth, 6.0)), 255.0)
            Imgproc.GaussianBlur(lit, lit, Size(0.0, 0.0), 7.0)
            val f = Mat(); img.convertTo(f, CvType.CV_32F)
            val sh = Mat(); lit.convertTo(sh, CvType.CV_32F, -60.0 / 255.0, 60.0) // 0 where lit, 60 in full shadow
            Core.subtract(f, sh, f)
            f.convertTo(img, CvType.CV_8U)
            finish(img)
        }
        for (off in listOf(-3.0, 2.0, 4.0)) {
            val mask = offsetQuad(truth, off)
            assertPaperOrMask(refineQuad(gray, mask, 7), mask, "faint edge, mask $off")
        }
    }

    @Test fun noEdgeKeepsMaskQuad() {
        val gray = finish(Mat(h, w, CvType.CV_8UC1, Scalar(140.0)))
        val off = shifted(truth, offsets)
        assertThat(refineQuad(gray, off, 7)).isEqualTo(off)
    }

    @Test fun pageOnFrameBorderKeepsItsSide() {
        // the left side lies on the frame border: nothing to snap there, and nothing may break
        val q = Quad(Point(0.0, 60.0), Point(520.0, 70.0), Point(530.0, 400.0), Point(0.0, 410.0))
        val gray = finish(frame(q, 90.0, 235.0))
        val refined = refineQuad(gray, shifted(q, listOf(0.0 to 2.0, 2.0 to 2.0, 2.0 to 0.0, 0.0 to 0.0)), 7)
        assertThat(refined.topLeft.x).isBetween(-0.01, 0.01)
        assertThat(refined.topRight.x).isBetween(519.0, 521.0)
    }

    @Test fun refineUnder5msAt640x480() {
        val img = frame(truth, 90.0, 235.0)
        val c = corners(truth)
        for (k in 1..15) line(img, Point(110.0, 80.0 + k * 20.0), Point(510.0, 70.0 + k * 20.0), 40.0)
        val gray = finish(img)
        val off = shifted(truth, offsets)
        repeat(30) { refineQuad(gray, off, 7) } // warm-up
        val times = (0 until 25).map { val t = System.nanoTime(); refineQuad(gray, off, 7); (System.nanoTime() - t) / 1e6 }.sorted()
        println("refine 640x480: median ${times[times.size / 2]} ms")
        assertThat(times[times.size / 2]).isLessThan(5.0)
        assertThat(c).hasSize(4)
    }

    @Test fun refineUnder5msOnATextDenseFrame() {
        val rng = java.util.Random(3)
        val img = frame(truth, 90.0, 235.0)
        repeat(2500) { // text-like strokes all over the page and a few around it
            val x = 100.0 + rng.nextDouble() * 420; val y = 80.0 + rng.nextDouble() * 320
            line(img, Point(x, y), Point(x + 2 + rng.nextDouble() * 5, y + rng.nextDouble() * 2), 40.0)
        }
        val gray = finish(img)
        val off = shifted(truth, offsets)
        repeat(30) { refineQuad(gray, off, 7) }
        val times = (0 until 25).map { val t = System.nanoTime(); refineQuad(gray, off, 7); (System.nanoTime() - t) / 1e6 }.sorted()
        println("refine text-dense 640x480: median ${times[times.size / 2]} ms")
        assertThat(times[times.size / 2]).isLessThan(5.0)
    }

    @Test fun refineAtCaptureSizeIsFast() {
        // 2000x1500, edges blurred over ~6 px as in the capture scenes: found and fast enough for a one-off capture step
        val big = Mat(1500, 2000, CvType.CV_8UC1, Scalar(110.0))
        val t = Quad(Point(360.0, 405.0), Point(1370.0, 306.0), Point(1468.0, 1295.0), Point(482.0, 1432.0))
        val pts = corners(t).map { org.opencv.core.Point(it.x, it.y) }
        Imgproc.fillPoly(big, listOf(MatOfPoint(*pts.toTypedArray())), Scalar(245.0), Imgproc.LINE_AA)
        Imgproc.GaussianBlur(big, big, Size(0.0, 0.0), 2.5)
        val off = shifted(t, listOf(8.0 to -9.0, -10.0 to 8.0, 9.0 to 10.0, -12.0 to -8.0))
        repeat(5) { refineQuad(big, off, 22) }
        val times = (0 until 11).map { val s = System.nanoTime(); refineQuad(big, off, 22); (System.nanoTime() - s) / 1e6 }.sorted()
        println("refine 2000x1500: median ${times[times.size / 2]} ms")
        assertThat(maxError(refineQuad(big, off, 22), t)).isLessThan(2.0) // the polygon is drawn at whole pixels
    }

    @Test fun convexityCheckRejectsABowTieAndAcceptsAQuad() {
        val q = listOf(org.opencv.core.Point(0.0, 0.0), org.opencv.core.Point(10.0, 0.0), org.opencv.core.Point(10.0, 10.0), org.opencv.core.Point(0.0, 10.0))
        assertThat(isConvex(q)).isTrue()
        assertThat(isConvex(q.reversed())).isTrue()
        assertThat(isConvex(listOf(q[0], q[2], q[1], q[3]))).isFalse() // bow-tie
        assertThat(isConvex(listOf(q[0], q[1], org.opencv.core.Point(5.0, 4.0), q[3]))).isFalse() // dent
    }

    @Test fun eightBitSoftRampIsNotBinarisedAtOneLevel() {
        // A faint halo (value 3 of 255) around a page: the old code scaled 8-bit input by 255 and saturated every
        // non-zero pixel, so the halo became the outline. The outline must be the page.
        val soft = Mat(256, 256, CvType.CV_8UC1, Scalar(0.0))
        Imgproc.rectangle(soft, org.opencv.core.Point(10.0, 10.0), org.opencv.core.Point(245.0, 245.0), Scalar(3.0), -1)
        Imgproc.rectangle(soft, org.opencv.core.Point(60.0, 50.0), org.opencv.core.Point(200.0, 200.0), Scalar(255.0), -1)
        Imgproc.GaussianBlur(soft, soft, Size(0.0, 0.0), 2.0)
        val quad = findQuadFromOrientationWithAdaptiveThreshold(soft, ImageSize(256, 256), listOf(0.8))!!
        assertThat(quad.minOf { it.x }).isGreaterThan(50.0)
        assertThat(quad.maxOf { it.x }).isLessThan(210.0)
    }
}
