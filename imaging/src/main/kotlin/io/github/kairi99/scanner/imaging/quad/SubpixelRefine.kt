// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.quad

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Moves each side of [quad] (mask pixels, origin at the top-left corner of the first pixel) onto the [level] of the
 * probability map [prob] (8-bit): along the normal of the side, the point where the bilinear probability drops through the level
 * is found at sub-pixel precision, a line is fitted through those points and the lines are intersected again.
 * A side without enough clean crossings keeps its line. Returns null if the result is not trustworthy.
 */
fun refineQuadToProbabilityMap(quad: List<Point>, prob: Mat, level: Double): List<Point>? {
    if (quad.size != 4 || prob.type() != CvType.CV_8UC1) return null
    val w = prob.cols()
    val h = prob.rows()
    val data = ByteArray(w * h)
    prob.get(0, 0, data)
    fun at(x: Int, y: Int) = (data[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)].toInt() and 255).toDouble()
    // Bilinear; the value of pixel (i, j) sits at its centre (i + 0.5, j + 0.5).
    fun sample(px: Double, py: Double): Double {
        val x = px - 0.5
        val y = py - 0.5
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        return (at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx) * (1 - fy) +
            (at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx) * fy
    }

    val cx = quad.map { it.x }.average()
    val cy = quad.map { it.y }.average()
    val pts = quad.sortedBy { atan2(it.y - cy, it.x - cx) }
    val lines = (0 until 4).map { i ->
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        (if (onFrameBorder(a, b, w, h)) null else sideLine(a, b, cx, cy, ::sample, w, h, level * 255.0)) ?: unit(a, b)
    }
    val out = (0 until 4).map { i -> intersect(lines[(i + 3) % 4], lines[i]) ?: return null }
    // Each corner must stay close to where it was (the model's own blur is about a pixel)
    for (i in 0 until 4) if (hypot(out[i].x - pts[i].x, out[i].y - pts[i].y) > MAX_CORNER_MOVE) return null
    if (!isConvex(out)) return null
    return out
}

private const val RANGE = 4.0
private const val STEP = 0.25
private const val MAX_CORNER_MOVE = 8.0
private const val MIN_POINTS = 8

internal class SideLine(val px: Double, val py: Double, val dx: Double, val dy: Double)

private fun unit(a: Point, b: Point): SideLine {
    val l = hypot(b.x - a.x, b.y - a.y)
    return SideLine(a.x, a.y, (b.x - a.x) / l, (b.y - a.y) / l)
}

private fun sideLine(
    a: Point, b: Point, cx: Double, cy: Double, sample: (Double, Double) -> Double, w: Int, h: Int, cut: Double,
): SideLine? {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len = hypot(dx, dy)
    if (len < 8) return null
    var nx = -dy / len
    var ny = dx / len
    if (nx * ((a.x + b.x) / 2 - cx) + ny * ((a.y + b.y) / 2 - cy) < 0) { nx = -nx; ny = -ny } // outward
    val n = (len / 4).toInt().coerceIn(MIN_POINTS, 48)
    val found = ArrayList<Point>()
    for (k in 0 until n) {
        val t = 0.1 + 0.8 * (k + 0.5) / n
        val bx = a.x + dx * t
        val by = a.y + dy * t
        // Outside the frame there is no edge to find (a page leaving the picture)
        if (bx + nx * RANGE !in 0.0..w.toDouble() || bx - nx * RANGE !in 0.0..w.toDouble() ||
            by + ny * RANGE !in 0.0..h.toDouble() || by - ny * RANGE !in 0.0..h.toDouble()) continue
        var best = Double.NaN
        var prev = sample(bx - nx * RANGE, by - ny * RANGE)
        var s = -RANGE
        while (s < RANGE - 1e-9) {
            val next = sample(bx + nx * (s + STEP), by + ny * (s + STEP))
            if (prev >= cut && next < cut) {
                val c = s + STEP * (prev - cut) / (prev - next)
                if (best.isNaN() || abs(c) < abs(best)) best = c
            }
            prev = next
            s += STEP
        }
        if (!best.isNaN()) found += Point(bx + nx * best, by + ny * best)
    }
    var pts: List<Point> = found
    repeat(2) {
        if (pts.size < MIN_POINTS) return null
        val l = fit(pts)
        pts = pts.filter { abs((it.x - l.px) * -l.dy + (it.y - l.py) * l.dx) <= 1.0 }
    }
    return if (pts.size >= MIN_POINTS) fit(pts) else null
}

/** Total least squares line; (dx, dy) is a unit vector. */
internal fun fit(p: List<Point>): SideLine {
    val mx = p.map { it.x }.average()
    val my = p.map { it.y }.average()
    var sxx = 0.0; var syy = 0.0; var sxy = 0.0
    for (q in p) { val x = q.x - mx; val y = q.y - my; sxx += x * x; syy += y * y; sxy += x * y }
    val ang = 0.5 * atan2(2 * sxy, sxx - syy)
    return SideLine(mx, my, kotlin.math.cos(ang), kotlin.math.sin(ang))
}

internal fun intersect(l1: SideLine, l2: SideLine): Point? {
    val det = l1.dx * l2.dy - l1.dy * l2.dx
    if (abs(det) < 0.2) return null
    val t = ((l2.px - l1.px) * l2.dy - (l2.py - l1.py) * l2.dx) / det
    return Point(l1.px + t * l1.dx, l1.py + t * l1.dy)
}

/** True if both ends of the side a-b lie on the same border of the w x h frame (within 1% of its size): the border is the side. */
internal fun onFrameBorder(a: Point, b: Point, w: Int, h: Int): Boolean {
    val tx = 0.01 * w
    val ty = 0.01 * h
    return (a.x <= tx && b.x <= tx) || (a.x >= w - tx && b.x >= w - tx) ||
        (a.y <= ty && b.y <= ty) || (a.y >= h - ty && b.y >= h - ty)
}

/** True if the corners, in order around the quad, turn the same way at every corner (and not in a straight line). */
internal fun isConvex(p: List<Point>): Boolean {
    var sign = 0
    for (i in p.indices) {
        val a = p[i]; val b = p[(i + 1) % p.size]; val c = p[(i + 2) % p.size]
        val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        val s = if (cross > 1e-9) 1 else if (cross < -1e-9) -1 else return false
        if (sign == 0) sign = s else if (s != sign) return false
    }
    return true
}
