// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private val PAGE_EDGE = SolidColor(Color(0xFFC4C8D2))
private val TITLE_LINE = SolidColor(Color(0xFF9AA2B3))
private val BODY_LINE = SolidColor(Color(0xFFD0D4DE))

private fun PathBuilder.bar(x: Float, y: Float, w: Float, h: Float) { // a rounded bar (radius h/2)
    val r = h / 2
    moveTo(x + r, y); lineTo(x + w - r, y); arcTo(r, r, 0f, false, true, x + w - r, y + h)
    lineTo(x + r, y + h); arcTo(r, r, 0f, false, true, x + r, y); close()
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy); arcTo(r, r, 0f, true, false, cx + r, cy); arcTo(r, r, 0f, true, false, cx - r, cy); close()
}

private fun page(b: ImageVector.Builder, x: Float, y: Float, title: Float, lines: List<Float>) {
    b.path(fill = SolidColor(Color.White), stroke = PAGE_EDGE, strokeLineWidth = 1f) {
        val w = 64f; val h = 84f; val r = 6f
        moveTo(x + r, y); lineTo(x + w - r, y); arcTo(r, r, 0f, false, true, x + w, y + r); lineTo(x + w, y + h - r)
        arcTo(r, r, 0f, false, true, x + w - r, y + h); lineTo(x + r, y + h); arcTo(r, r, 0f, false, true, x, y + h - r)
        lineTo(x, y + r); arcTo(r, r, 0f, false, true, x + r, y); close()
    }
    b.path(fill = TITLE_LINE) { bar(x + 10, y + 14, title, 5f) }
    b.path(fill = BODY_LINE) { lines.forEachIndexed { i, w -> bar(x + 10, y + 28 + i * 10, w, 4f) } }
}

/** The empty Home picture (mockup screen 12): two sheets in a scan frame with a plus. Drawn here, no image file. */
fun emptyIllustration(background: Color, frame: Color, dot: Color, plus: Color): ImageVector =
    ImageVector.Builder("EmptyScans", 208.dp, 166.dp, 200f, 160f).apply {
        path(fill = SolidColor(background)) { circle(100f, 82f, 68f) }
        group(rotate = -9f, pivotX = 78f, pivotY = 86f) { page(this@apply, 52f, 40f, 30f, listOf(44f, 40f)) }
        group(rotate = 7f, pivotX = 110f, pivotY = 84f) { page(this@apply, 82f, 36f, 34f, listOf(44f, 40f, 44f, 26f)) }
        path(stroke = SolidColor(frame), strokeLineWidth = 3f, strokeLineCap = StrokeCap.Round) {
            moveTo(46f, 62f); verticalLineTo(50f); arcTo(6f, 6f, 0f, false, true, 52f, 44f); horizontalLineTo(64f)
            moveTo(156f, 44f); horizontalLineTo(168f); arcTo(6f, 6f, 0f, false, true, 174f, 50f); verticalLineTo(62f)
            moveTo(174f, 112f); verticalLineTo(120f); arcTo(6f, 6f, 0f, false, true, 168f, 126f); horizontalLineTo(156f)
            moveTo(64f, 126f); horizontalLineTo(52f); arcTo(6f, 6f, 0f, false, true, 46f, 120f); verticalLineTo(112f)
        }
        path(fill = SolidColor(dot)) { circle(162f, 38f, 9f) }
        path(stroke = SolidColor(plus), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round) {
            moveTo(162f, 33f); verticalLineTo(43f); moveTo(157f, 38f); horizontalLineTo(167f)
        }
    }.build()
