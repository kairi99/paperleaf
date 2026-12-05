// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PaperSize(val widthMm: Double, val heightMm: Double) { A4(210.0, 297.0), LETTER(215.9, 279.4) }

/** Letter for the United States, Canada and Mexico (ISO country codes, any case); A4 for everything else, including "". */
fun paperSizeForRegion(country: String): PaperSize =
    if (country.uppercase(Locale.ROOT) in setOf("US", "CA", "MX")) PaperSize.LETTER else PaperSize.A4

/** A box in page pixels. */
data class PxBox(val x: Int, val y: Int, val width: Int, val height: Int)

/** The page size and the two card boxes, in pixels at [CARD_PAGE_DPI]. */
data class CardLayout(val pageWidth: Int, val pageHeight: Int, val front: PxBox, val back: PxBox)

const val CARD_PAGE_DPI = 150
const val CARD_WIDTH_MM = 85.6
const val CARD_HEIGHT_MM = 54.0
const val CARD_GAP_MM = 20.0

/** Front above back, both centred on the page with a 20 mm gap between them, the pair centred top to bottom. */
fun cardPageLayout(paper: PaperSize): CardLayout {
    fun px(mm: Double) = (mm / 25.4 * CARD_PAGE_DPI).roundToInt()
    val pageW = px(paper.widthMm)
    val pageH = px(paper.heightMm)
    val cardW = px(CARD_WIDTH_MM)
    val cardH = px(CARD_HEIGHT_MM)
    val top = (pageH - (2 * cardH + px(CARD_GAP_MM))) / 2
    val x = (pageW - cardW) / 2
    return CardLayout(pageW, pageH, PxBox(x, top, cardW, cardH), PxBox(x, top + cardH + px(CARD_GAP_MM), cardW, cardH))
}

/** Both sides (BGR) on a white paper page, scaled so the longest page side is at most [maxLongSide]. */
fun composeCard(front: Mat, back: Mat?, maxLongSide: Int, paper: PaperSize): Mat {
    val layout = cardPageLayout(paper)
    val f = min(1.0, maxLongSide.toDouble() / max(layout.pageWidth, layout.pageHeight))
    val canvas = Mat(max(1, (layout.pageHeight * f).roundToInt()), max(1, (layout.pageWidth * f).roundToInt()), CvType.CV_8UC3, Scalar(255.0, 255.0, 255.0))
    try {
        placeInBox(canvas, front, layout.front, f)
        if (back != null) placeInBox(canvas, back, layout.back, f)
        return canvas
    } catch (e: Throwable) {
        canvas.release(); throw e
    }
}

// Scaled to fit the box, keeping its proportions, and centred in it.
private fun placeInBox(canvas: Mat, side: Mat, box: PxBox, f: Double) {
    val bw = box.width * f; val bh = box.height * f
    val s = min(bw / side.cols(), bh / side.rows())
    val w = min(canvas.cols(), max(1, (side.cols() * s).roundToInt()))
    val h = min(canvas.rows(), max(1, (side.rows() * s).roundToInt()))
    val x = ((box.x * f + (bw - w) / 2).roundToInt()).coerceIn(0, canvas.cols() - w)
    val y = ((box.y * f + (bh - h) / 2).roundToInt()).coerceIn(0, canvas.rows() - h)
    val resized = Mat()
    val target = canvas.submat(Rect(x, y, w, h))
    try {
        Imgproc.resize(side, resized, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, if (s < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
        resized.copyTo(target)
    } finally {
        resized.release(); target.release()
    }
}
