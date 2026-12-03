// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import io.github.kairi99.scanner.imaging.enhanceGrayscaleImage
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.imaging.filters.applyFilter
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

class OcrInputTest {
    init { nu.pattern.OpenCV.loadLocally() }

    // A photo with some shading and a dark block, so every filter really changes its pixels.
    private fun photo(w: Int, h: Int) = Mat(h, w, CvType.CV_8UC3, Scalar(150.0, 160.0, 170.0)).also {
        Imgproc.rectangle(it, org.opencv.core.Point(w * 0.2, h * 0.2), org.opencv.core.Point(w * 0.6, h * 0.4), Scalar(30.0, 40.0, 50.0), -1)
        Imgproc.circle(it, org.opencv.core.Point(w * 0.7, h * 0.7), h / 8, Scalar(200.0, 90.0, 20.0), -1)
    }

    private fun bytes(m: Mat) = ByteArray(m.total().toInt() * m.channels()).also { m.get(0, 0, it) }

    @Test fun ocrIgnoresFilter() {
        val src = photo(600, 400)
        val corners = listOf(0.05, 0.05, 0.95, 0.05, 0.95, 0.95, 0.05, 0.95)
        val reference = renderOcrInput(src, corners, 90)
        val referenceBytes = bytes(reference)
        assertThat(reference.channels()).isEqualTo(1)
        val straight = renderSide(src, corners, 90)
        var filtersThatWouldChangePixels = 0
        for (f in PageFilter.entries) {
            val again = renderOcrInput(src, corners, 90) // the page's filter is not an input, so it cannot matter
            assertThat(bytes(again)).describedAs(f.name).isEqualTo(referenceBytes)
            val filtered = applyFilter(straight, f)
            val grey = Mat().also { Imgproc.cvtColor(filtered, it, Imgproc.COLOR_BGR2GRAY) }
            if (!bytes(grey).contentEquals(referenceBytes)) filtersThatWouldChangePixels++
            again.release(); filtered.release(); grey.release()
        }
        assertThat(filtersThatWouldChangePixels).describedAs("the test photo must be changed by filters").isGreaterThanOrEqualTo(3)
        reference.release(); straight.release(); src.release()
    }

    @Test fun usesStage0Enhancement() {
        val src = photo(600, 400)
        val out = renderOcrInput(src, null, 0)
        val enhanced = enhanceGrayscaleImage(src)
        val expected = Mat().also { Imgproc.cvtColor(enhanced, it, Imgproc.COLOR_BGR2GRAY) }
        assertThat(bytes(out)).isEqualTo(bytes(expected))
        listOf(src, out, enhanced, expected).forEach { it.release() }
    }

    @Test fun longSideIsCappedAtStage0SizeAndNeverScaledUp() {
        val big = photo(6000, 4000)
        val capped = renderOcrInput(big, null, 0)
        assertThat(capped.cols()).isEqualTo(1754); assertThat(abs(capped.rows() - 1169)).isLessThanOrEqualTo(1)
        val tall = renderOcrInput(big, null, 90)
        assertThat(tall.rows()).isEqualTo(1754)
        val small = photo(800, 500)
        val same = renderOcrInput(small, null, 0)
        assertThat(same.cols()).isEqualTo(800); assertThat(same.rows()).isEqualTo(500)
        listOf(big, capped, tall, small, same).forEach { it.release() }
    }

    @Test fun cardSideRegionMatchesTheComposedLayout() {
        val layout = cardPageLayout(PaperSize.A4)
        // A side with the card's own proportions fills its box exactly.
        val r = cardSideRegion(layout, layout.front, 856, 540)
        assertThat(abs(r[0] * layout.pageWidth - layout.front.x)).isLessThanOrEqualTo(1.0)
        assertThat(abs(r[1] * layout.pageHeight - layout.front.y)).isLessThanOrEqualTo(1.0)
        assertThat(abs(r[2] * layout.pageWidth - layout.front.width)).isLessThanOrEqualTo(1.0)
        // A square side is fitted by height and centred across the box.
        val sq = cardSideRegion(layout, layout.back, 500, 500)
        assertThat(sq[3] * layout.pageHeight).isEqualTo(layout.back.height.toDouble(), org.assertj.core.data.Offset.offset(1.0))
        assertThat(abs((sq[0] + sq[2] / 2) * layout.pageWidth - (layout.back.x + layout.back.width / 2.0))).isLessThanOrEqualTo(1.0)
        assertThat(sq.all { it in 0.0..1.0 }).isTrue()
    }
}
