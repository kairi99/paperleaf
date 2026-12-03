// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import kotlin.math.abs

class RenderPageTest {
    init { nu.pattern.OpenCV.loadLocally() }

    private fun image(w: Int, h: Int) = Mat(h, w, CvType.CV_8UC3, Scalar(10.0, 20.0, 30.0))

    @Test fun renderSideWithoutCornersUsesWholeImage() {
        val src = image(200, 100)
        val out = renderSide(src, null, 0)
        assertThat(out.cols()).isEqualTo(200); assertThat(out.rows()).isEqualTo(100)
        assertThat(out.get(50, 100).toList()).isEqualTo(listOf(10.0, 20.0, 30.0))
        out.release(); src.release()
    }

    @Test fun rotation90SwapsSize() {
        val src = image(200, 100)
        val out = renderSide(src, null, 90)
        assertThat(out.cols()).isEqualTo(100); assertThat(out.rows()).isEqualTo(200)
        val crop = renderSide(src, listOf(0.0, 0.0, 1.0, 0.0, 1.0, 0.5, 0.0, 0.5), 90) // top half: 200 x 50 turned
        assertThat(abs(crop.cols() - 50)).isLessThanOrEqualTo(1); assertThat(abs(crop.rows() - 200)).isLessThanOrEqualTo(1)
        out.release(); crop.release(); src.release()
    }

    @Test fun rotationMustBeRightAngle() {
        val src = image(20, 10)
        for (bad in listOf(45, -90, 360, 91)) {
            assertThatThrownBy { renderSide(src, null, bad) }.isInstanceOf(IllegalArgumentException::class.java)
        }
        src.release()
    }

    @Test fun cornersCropToTheQuad() {
        val src = image(400, 200)
        val out = renderSide(src, listOf(0.25, 0.0, 0.75, 0.0, 0.75, 1.0, 0.25, 1.0), 0) // middle half: 200 x 200
        assertThat(abs(out.cols() - 200)).isLessThanOrEqualTo(1); assertThat(abs(out.rows() - 200)).isLessThanOrEqualTo(1)
        out.release(); src.release()
    }
}
