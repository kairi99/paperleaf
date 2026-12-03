// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import java.util.Locale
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
