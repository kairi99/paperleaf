// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.filters

import org.assertj.core.api.Assertions.assertThat
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc

class FilterSpeedTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private fun page(w: Int, h: Int): Mat {
        val img = Mat(h, w, CvType.CV_8UC3, Scalar(225.0, 222.0, 219.0))
        for (row in 0 until h / 30) for (x in 0 until w / 40) {
            val x0 = 20 + x * 40
            Imgproc.rectangle(img, Point(x0.toDouble(), 20.0 + row * 30), Point(x0 + 25.0, 30.0 + row * 30), Scalar(40.0, 40.0, 40.0), Imgproc.FILLED)
        }
        return img
    }

    private fun medianMs(img: Mat, f: PageFilter, runs: Int): Double {
        applyFilter(img, f).release() // warm-up
        val t = DoubleArray(runs) {
            val s = System.nanoTime()
            applyFilter(img, f).release()
            (System.nanoTime() - s) / 1e6
        }
        t.sort()
        return t[runs / 2]
    }

    @Test
    fun lightenIsNotMuchSlowerThanEnhance() {
        val img = page(1600, 1200)
        try {
            val enhance = medianMs(img, PageFilter.ENHANCE, 5)
            val lighten = medianMs(img, PageFilter.LIGHTEN, 5)
            assertThat(lighten).describedAs("lighten $lighten ms, enhance $enhance ms").isLessThanOrEqualTo(enhance * 2)
        } finally {
            img.release()
        }
    }

    /** Run with TIMINGS=1 to print every filter's median time at 1600 and 4000 px. */
    @Test
    fun printTimings() {
        assumeTrue(System.getenv("TIMINGS") != null)
        for ((w, h) in listOf(1600 to 1200, 4000 to 3000)) {
            val img = page(w, h)
            for (f in PageFilter.values()) println("TIMING ${w}px ${f.name} ${"%.0f".format(medianMs(img, f, 3))} ms")
            img.release()
        }
    }
}
