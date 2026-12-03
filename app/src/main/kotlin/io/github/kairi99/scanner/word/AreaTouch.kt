// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import kotlin.math.max
import kotlin.math.min

data class Rect4(val left: Float, val top: Float, val right: Float, val bottom: Float)

private fun overlaps(a: Rect4, b: Rect4) = min(a.right, b.right) > max(a.left, b.left) && min(a.bottom, b.bottom) > max(a.top, b.top)

/**
 * Where each area can be tapped: the area itself, grown to at least [minSize] on each side (centred), but the growth never
 * enters another area or an earlier area's region, so two small neighbours can't take each other's taps.
 */
fun touchRegions(boxes: List<Rect4>, minSize: Float): List<Rect4> {
    val out = ArrayList<Rect4>()
    for ((i, b) in boxes.withIndex()) {
        val cx = (b.left + b.right) / 2; val cy = (b.top + b.bottom) / 2
        var r = Rect4(min(b.left, cx - minSize / 2), min(b.top, cy - minSize / 2), max(b.right, cx + minSize / 2), max(b.bottom, cy + minSize / 2))
        val others = boxes.filterIndexed { j, _ -> j != i } + out
        for (o in others) {
            if (!overlaps(r, o)) continue
            val dx = min(r.right, o.right) - max(r.left, o.left); val dy = min(r.bottom, o.bottom) - max(r.top, o.top)
            r = if (dx <= dy) {
                if (cx >= (o.left + o.right) / 2) r.copy(left = max(r.left, min(b.left, o.right))) else r.copy(right = min(r.right, max(b.right, o.left)))
            } else {
                if (cy >= (o.top + o.bottom) / 2) r.copy(top = max(r.top, min(b.top, o.bottom))) else r.copy(bottom = min(r.bottom, max(b.bottom, o.top)))
            }
        }
        out += r
    }
    return out
}

/**
 * Where a chip of [w] x [h] goes relative to its area's top-left corner (all px; the area starts at [left], [top] on a page
 * [pageW] wide). Above the corner with a [gap] when that stays on the page, else inside the corner; always within the page's width.
 */
fun chipOffset(left: Float, top: Float, w: Float, h: Float, pageW: Float, gap: Float, shift: Float): Pair<Float, Float> {
    val x = (-shift).coerceIn(-left, max(-left, pageW - left - w))
    val y = if (top - h - gap >= 0f) -h - gap else gap
    return x to y
}
