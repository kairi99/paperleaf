// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import org.junit.Test

class DetectionSmokeTest {
    init { nu.pattern.OpenCV.loadLocally() }

    @Test fun findsARectangle() {
        val mask = object : Mask {
            override val width = 256
            override val height = 256
            override fun toMat(): Mat = Mat.zeros(256, 256, CvType.CV_8UC1).also {
                Imgproc.rectangle(it, org.opencv.core.Point(48.0, 32.0),
                    org.opencv.core.Point(208.0, 224.0), Scalar(255.0), -1)
            }
        }
        val quad = detectDocumentQuad(mask, ImageSize(640.0, 640.0), Mode.LIVE_ANALYSIS)!!
        assertThat(quad.topLeft.x).isCloseTo(48.0, within(4.0))
        assertThat(quad.topLeft.y).isCloseTo(32.0, within(4.0))
        assertThat(quad.bottomRight.x).isCloseTo(208.0, within(4.0))
        assertThat(quad.bottomRight.y).isCloseTo(224.0, within(4.0))
    }

    @Test fun blankMaskHasNoPage() {
        val mask = object : Mask {
            override val width = 256
            override val height = 256
            override fun toMat(): Mat = Mat.zeros(256, 256, CvType.CV_8UC1)
        }
        assertThat(detectDocumentQuad(mask, ImageSize(640.0, 640.0), Mode.LIVE_ANALYSIS)).isNull()
    }

    // 1.2.0 phone report: a photo of a wall got a tiny outline (no "edges not found" hint, and a page of a few pixels).
    @Test fun tinyBlobIsNotAPageInCapture() {
        val mask = object : Mask {
            override val width = 256
            override val height = 256
            override fun toMat(): Mat = Mat.zeros(256, 256, CvType.CV_8UC1).also {
                Imgproc.rectangle(it, org.opencv.core.Point(100.0, 100.0), org.opencv.core.Point(124.0, 118.0), Scalar(255.0), -1) // 0.7% of the frame
            }
        }
        assertThat(detectDocumentQuad(mask, ImageSize(640.0, 640.0), Mode.CAPTURE)).isNull()
    }
}
