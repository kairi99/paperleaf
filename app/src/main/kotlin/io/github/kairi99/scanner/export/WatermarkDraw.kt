// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.withSave

private const val FILL_RGB = 0x4D4D4D
private const val OUTLINE_RGB = 0xFFFFFF
private const val OUTLINE_WIDTH = 0.12f // of the font size

/** One pass of the watermark: [stroke] draws the outline (width [widthRatio] of the font size), else the fill. [argb] includes the strength's alpha. */
data class WatermarkPass(val stroke: Boolean, val argb: Int, val widthRatio: Float)

/** The outline first (white), then the fill (dark grey #4D4D4D), so the text shows on white, grey and coloured areas. */
fun watermarkPasses(strength: WatermarkStrength): List<WatermarkPass> {
    val a = Math.round(strength.alpha * 255) shl 24
    return listOf(WatermarkPass(true, a or OUTLINE_RGB, OUTLINE_WIDTH), WatermarkPass(false, a or FILL_RGB, 0f))
}

/** Draws the watermark on a [w] x [h] canvas with [typeface] (Inter semibold): a white outline, then the grey fill, at the strength's opacity, anti-aliased. */
fun drawWatermark(canvas: Canvas, w: Int, h: Int, spec: WatermarkSpec, typeface: Typeface) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface }
    val l = watermarkLayout(w.toFloat(), h.toFloat(), spec.text, { t, size -> paint.textSize = size; paint.measureText(t) }, spec.position)
    paint.textSize = l.fontSize
    canvas.withSave {
        if (spec.position == WatermarkPosition.DIAGONAL) {
            canvas.rotate(l.angleDeg, l.x, l.y)
            paint.textAlign = Paint.Align.CENTER
        } else {
            paint.textAlign = Paint.Align.RIGHT
        }
        val y = if (spec.position == WatermarkPosition.DIAGONAL) l.y + l.fontSize * 0.35f else l.y // 0.35: centres the capital letters on the pivot
        for (pass in watermarkPasses(spec.strength)) {
            paint.color = pass.argb
            paint.style = if (pass.stroke) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = pass.widthRatio * l.fontSize
            canvas.drawText(spec.text, l.x, y, paint)
        }
    }
}
