// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.quad

import io.github.kairi99.scanner.imaging.ImageSize
import io.github.kairi99.scanner.imaging.Mask
import io.github.kairi99.scanner.imaging.Mode
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.clampToFrame
import io.github.kairi99.scanner.imaging.detectDocumentQuad
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** Pages that touch or leave the frame: an outline is still found, clamped to the frame. */
class FrameEdgeTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private val w = 640
    private val h = 480

    private fun maskOf(prob: Mat) = object : Mask {
        override val width = prob.cols()
        override val height = prob.rows()
        override fun toMat(): Mat = Mat().also { Imgproc.threshold(prob, it, 127.0, 255.0, Imgproc.THRESH_BINARY) }
        override fun toProbabilityMat(): Mat = prob.clone()
    }

    /** Soft mask of the rectangle [x0, x1] x [y0, y1] (mask pixels, 256x256), as the model would draw it. */
    private fun soft(x0: Double, y0: Double, x1: Double, y1: Double): Mat {
        val m = Mat(256, 256, CvType.CV_8UC1, Scalar(0.0))
        Imgproc.rectangle(m, Point(x0, y0), Point(x1, y1), Scalar(255.0), -1)
        Imgproc.GaussianBlur(m, m, Size(0.0, 0.0), 1.2)
        return m
    }

    /** Frame: table [bg], paper [paper] on the rectangle [x0, x1] x [y0, y1] in frame pixels. */
    private fun frame(x0: Double, y0: Double, x1: Double, y1: Double, bg: Double = 80.0, paper: Double = 235.0): Mat {
        val g = Mat(h, w, CvType.CV_8UC1, Scalar(bg))
        Imgproc.rectangle(g, Point(x0, y0), Point(x1, y1), Scalar(paper), -1)
        Imgproc.GaussianBlur(g, g, Size(0.0, 0.0), 0.7)
        return g
    }

    private fun detect(mask: Mat, gray: Mat?): Quad? = detectDocumentQuad(maskOf(mask), ImageSize(w, h), Mode.LIVE_ANALYSIS, gray)

    private fun corners(q: Quad) = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)

    @Test fun pageTouchingFrameStillGetsQuad() {
        // the page leaves the frame on the right: the mask is cut by the frame; the quad's right side is the frame border
        val q = detect(soft(60.0, 40.0, 300.0, 210.0), frame(150.0, 75.0, 700.0, 395.0))!!
        val c = corners(q)
        assertThat(c).allSatisfy { assertThat(it.x).isBetween(0.0, 256.0); assertThat(it.y).isBetween(0.0, 256.0) }
        assertThat(c.count { it.x > 255.0 }).isEqualTo(2)
        assertThat(c.minOf { it.x }).isBetween(58.0, 62.0)
    }

    @Test fun raggedMaskWhereThePageLeavesTheFrameStillGetsQuad() {
        // the model's mask is ragged and stops 10 to 25 mask px short of the right border, so the outline follows its ragged edge
        val m = soft(60.0, 40.0, 240.0, 210.0)
        for (y in 40..210 step 6) Imgproc.rectangle(m, Point(235.0, y.toDouble()), Point(235.0 + (y * 7 % 21), y + 5.0), Scalar(255.0), -1)
        val q = detect(m, frame(150.0, 75.0, 700.0, 395.0))
        assertThat(q).isNotNull
        assertThat(corners(q!!).count { it.x > 235.0 }).isEqualTo(2)
    }

    @Test fun cornersJustOutsideTheFrameAreClampedNotRejected() {
        val size = ImageSize(256, 256)
        val c = listOf(Point(-5.0, 10.0), Point(260.0, 12.0), Point(250.0, 250.0), Point(5.0, 262.0))
        val clamped = clampToFrame(c, size)!!
        assertThat(clamped.map { it.x to it.y }).containsExactly(0.0 to 10.0, 256.0 to 12.0, 250.0 to 250.0, 5.0 to 256.0)
        assertThat(clampToFrame(listOf(Point(-20.0, 10.0), c[1], c[2], c[3]), size)).isNull() // 8% outside: not a page leaving the frame
    }

    private fun bottom(q: Quad) = corners(q).maxOf { it.y }

    @Test fun whitePageOnNearWhiteDeskInsideFrameKeepsItsSide() {
        // desk 1, 2 or 3 grey levels under the paper; the page ends 40 to 120 px above the border (mask bottom
        // at 215 of 256); the side stays on the mask line, nothing grows to the frame border
        for (d in listOf(1.0, 2.0, 3.0)) {
            val q = detect(soft(60.0, 30.0, 190.0, 215.0), frame(150.0, 56.0, 480.0, 405.0, bg = 235.0 - d))!!
            assertThat(bottom(q)).describedAs("desk $d under paper").isBetween(205.0, 218.0)
        }
    }

    @Test fun whitePageOnNearWhiteDeskInsideCaptureFrameKeepsItsSide() {
        val cw = 2000; val ch = 1500
        for (d in listOf(1.0, 2.0, 3.0)) {
            val g = Mat(ch, cw, CvType.CV_8UC1, Scalar(235.0 - d))
            Imgproc.rectangle(g, Point(470.0, 176.0), Point(1485.0, 1262.0), Scalar(235.0), -1)
            Imgproc.GaussianBlur(g, g, Size(0.0, 0.0), 2.5)
            val m = soft(60.0, 30.0, 190.0, 215.0)
            val q = detectDocumentQuad(maskOf(m), ImageSize(cw, ch), Mode.CAPTURE, g)!!
            assertThat(bottom(q)).describedAs("desk $d under paper").isBetween(205.0, 218.0)
        }
    }

    @Test fun sheetUnderneathReachingBorderKeepsItsSide() {
        // a second sheet of the same grey runs from the top sheet's bottom edge to the frame border
        val g = frame(150.0, 56.0, 480.0, 405.0)
        Imgproc.rectangle(g, Point(150.0, 405.0), Point(480.0, 600.0), Scalar(232.0), -1)
        Imgproc.line(g, Point(150.0, 405.0), Point(480.0, 405.0), Scalar(215.0), 1)
        val q = detect(soft(60.0, 30.0, 190.0, 215.0), g)!!
        assertThat(bottom(q)).isLessThan(222.0)
    }

    @Test fun blobAtBorderGetsNoOutline() {
        // a hand-like irregular blob touching the right border is not a page
        val m = Mat(256, 256, CvType.CV_8UC1, Scalar(0.0))
        Imgproc.ellipse(m, Point(240.0, 120.0), Size(60.0, 45.0), 20.0, 0.0, 360.0, Scalar(255.0), -1)
        for (k in 0 until 5) Imgproc.ellipse(m, Point(200.0 - 8 * k, 70.0 + 22 * k), Size(14.0, 8.0), 30.0 * k, 0.0, 360.0, Scalar(255.0), -1)
        Imgproc.GaussianBlur(m, m, Size(0.0, 0.0), 1.5)
        assertThat(detect(m, frame(100.0, 100.0, 700.0, 300.0))).isNull()
    }
}
