// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln

/** Masks rendered from a known quad must give that quad back, with no half-pixel bias and no shrinking. */
class SubpixelQuadTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private val size = 256
    private val ss = 8

    /**
     * Probabilities like the model's: a sigmoid of the signed distance to the quad edge (in mask px), of width [s],
     * that crosses [EDGE_LEVEL] exactly on the edge (the model's output is a little fat, see EDGE_LEVEL).
     */
    private fun render(poly: List<Pair<Double, Double>>, s: Double): Mat {
        val big = Mat.zeros(size * ss, size * ss, CvType.CV_8UC1)
        // supersampled pixel j covers [j/ss, (j+1)/ss), its centre is at (j + 0.5) / ss
        val pts = poly.map { org.opencv.core.Point(it.first * ss - 0.5, it.second * ss - 0.5) }
        Imgproc.fillPoly(big, listOf(MatOfPoint(*pts.toTypedArray())), Scalar(255.0))
        val inv = Mat()
        Core.bitwise_not(big, inv)
        val dIn = Mat(); val dOut = Mat()
        Imgproc.distanceTransform(big, dIn, Imgproc.DIST_L2, Imgproc.DIST_MASK_PRECISE)
        Imgproc.distanceTransform(inv, dOut, Imgproc.DIST_L2, Imgproc.DIST_MASK_PRECISE)
        val signed = Mat()
        Core.subtract(dIn, dOut, signed)
        Core.multiply(signed, Scalar(1.0 / ss), signed) // mask px, positive inside
        val c = s * ln(EDGE_LEVEL / (1 - EDGE_LEVEL))
        val prob = Mat(); Core.add(signed, Scalar(c), prob); Core.multiply(prob, Scalar(-1.0 / s), prob)
        Core.exp(prob, prob); Core.add(prob, Scalar(1.0), prob); Core.divide(1.0, prob, prob)
        val small = Mat()
        Imgproc.resize(prob, small, Size(size.toDouble(), size.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        return Mat().also { small.convertTo(it, CvType.CV_8U, 255.0) }
    }

    private fun mask(m: Mat) = object : Mask {
        override val width = size
        override val height = size
        override fun toMat(): Mat = Mat().also { Imgproc.threshold(m, it, 127.0, 255.0, Imgproc.THRESH_BINARY) }
        override fun toProbabilityMat(): Mat = m.clone()
    }

    private fun cornerError(q: Quad, truth: List<Pair<Double, Double>>): Double {
        val c = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        return truth.maxOf { t -> c.minOf { hypot(it.x - t.first, it.y - t.second) } }
    }

    private val tilted = listOf(52.3 to 40.7, 201.6 to 35.2, 214.9 to 208.4, 40.2 to 219.6)
    private val rect = listOf(48.0 to 32.0, 208.0 to 32.0, 208.0 to 224.0, 48.0 to 224.0)
    private val frame = ImageSize(256, 256)

    @Test fun maskRenderedFromAQuadGivesTheQuadBack() {
        for (mode in listOf(Mode.LIVE_ANALYSIS, Mode.CAPTURE)) {
            val q = detectDocumentQuad(mask(render(tilted, 0.25)), frame, mode)!!
            assertThat(cornerError(q, tilted)).isLessThan(0.6)
        }
    }

    @Test fun axisAlignedQuadHasNoHalfPixelShift() {
        val q = detectDocumentQuad(mask(render(rect, 0.25)), frame, Mode.LIVE_ANALYSIS)!!
        assertThat(cornerError(q, rect)).isLessThan(0.6)
    }

    @Test fun softBoundaryNoLongerShrinksQuad() {
        val q = detectDocumentQuad(mask(render(tilted, 1.0)), frame, Mode.LIVE_ANALYSIS)!!
        assertThat(cornerError(q, tilted)).isLessThan(1.5)
    }
}
