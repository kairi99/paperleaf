// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import io.github.kairi99.scanner.imaging.enhanceGrayscaleImage
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The longest side of an OCR image. An early OCR test measured 99.5 to 99.85% on 1240 x 1754 pages (150 dpi A4) that
 * were never scaled, so this is that size, not 3000.
 */
const val OCR_MAX_LONG_SIDE = 1754

/**
 * The image Tesseract reads for one photo side: straightened and turned like the page ([renderSide]), the long side at most
 * [OCR_MAX_LONG_SIDE] (never scaled up), then `enhanceGrayscaleImage`: exactly the preparation that was measured. There is deliberately no filter argument: the page's filter
 * never changes what is read. Returns a NEW single-channel Mat; the input is not changed.
 */
fun renderOcrInput(uprightBgr: Mat, corners: List<Double>?, rotation: Int): Mat {
    val page = renderSide(uprightBgr, corners, rotation)
    var scaled: Mat? = null
    var enhanced: Mat? = null
    try {
        val long = max(page.cols(), page.rows())
        val src = if (long <= OCR_MAX_LONG_SIDE) page else {
            val s = OCR_MAX_LONG_SIDE.toDouble() / long
            Mat().also {
                Imgproc.resize(page, it, Size(max(1, (page.cols() * s).roundToInt()).toDouble(), max(1, (page.rows() * s).roundToInt()).toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                scaled = it
            }
        }
        enhanced = enhanceGrayscaleImage(src) // grey in 3 channels, as measured
        return Mat().also { Imgproc.cvtColor(enhanced, it, Imgproc.COLOR_BGR2GRAY) }
    } finally {
        page.release(); scaled?.release(); enhanced?.release()
    }
}

/**
 * Where a [sideW] x [sideH] image sits on the composed ID-card page, as (x, y, width, height) in 0 to 1 of the page. Same
 * fit-and-centre rule as the renderer's card composing, worked out at layout size, so OCR boxes match the page used for PDF.
 */
fun cardSideRegion(layout: CardLayout, box: PxBox, sideW: Int, sideH: Int): List<Double> {
    val s = min(box.width.toDouble() / sideW, box.height.toDouble() / sideH)
    val w = min(layout.pageWidth, max(1, (sideW * s).roundToInt()))
    val h = min(layout.pageHeight, max(1, (sideH * s).roundToInt()))
    val x = (box.x + (box.width - w) / 2.0).roundToInt().coerceIn(0, layout.pageWidth - w)
    val y = (box.y + (box.height - h) / 2.0).roundToInt().coerceIn(0, layout.pageHeight - h)
    return listOf(x.toDouble() / layout.pageWidth, y.toDouble() / layout.pageHeight, w.toDouble() / layout.pageWidth, h.toDouble() / layout.pageHeight)
}
