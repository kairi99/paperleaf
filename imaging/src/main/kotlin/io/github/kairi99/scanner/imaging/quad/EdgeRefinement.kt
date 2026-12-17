// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.quad

import io.github.kairi99.scanner.imaging.ImageSize
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.clampToFrame
import org.opencv.core.CvType
import org.opencv.core.Mat
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import io.github.kairi99.scanner.imaging.Point as P
import org.opencv.core.Point

/**
 * Snaps each side of [quad] (pixels of [gray], origin at the top-left corner of the first pixel) to the paper's real
 * edge in the image. About 24 positions along the side are searched within [searchPx] along the normal for a sharp
 * brightness step of the same direction on every position; a line that most positions agree on (within 1.5 px, at
 * least 60%, and within 4 degrees of the old side) wins. A candidate needs paper-like grey just inside it and
 * something else just outside, and among the lines with the top support the outermost wins.
 * A side without such a line keeps its old line; a side lying on the frame border is left alone. If the result moves a
 * corner more than 4% of the diagonal, is more than 5% outside the frame or is not convex,
 * the old quad is returned.
 */
fun refineQuad(gray: Mat, quad: Quad, searchPx: Int): Quad {
    if (gray.type() != CvType.CV_8UC1 || gray.cols() < 16 || gray.rows() < 16) return quad
    val c = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
    val out = refineCorners(gray, c.map { Point(it.x, it.y) }, searchPx.toDouble()) ?: return quad
    return Quad(P(out[0].x, out[0].y), P(out[1].x, out[1].y), P(out[2].x, out[2].y), P(out[3].x, out[3].y))
}

/** Same on corners in order around the quad (any winding); null when nothing changed or the result is rejected. */
internal fun refineCorners(gray: Mat, quad: List<Point>, searchPx: Double): List<Point>? {
    val w = gray.cols()
    val h = gray.rows()
    val data = ByteArray(w * h)
    gray.get(0, 0, data)
    fun at(x: Int, y: Int) = (data[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)].toInt() and 255).toDouble()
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
    var changed = false
    val lines = (0 until 4).map { i ->
        val a = quad[i]
        val b = quad[(i + 1) % 4]
        // a side on the frame border has nothing to snap to
        val snapped = if (onFrameBorder(a, b, w, h)) null else snapSide(a, b, cx, cy, ::sample, w, h, searchPx)
        if (snapped != null) changed = true
        snapped ?: unitLine(a, b)
    }
    if (!changed) return null
    val out = (0 until 4).map { i -> intersect(lines[(i + 3) % 4], lines[i]) ?: return null }
    val diag = hypot(w.toDouble(), h.toDouble())
    for (i in 0 until 4) {
        if (hypot(out[i].x - quad[i].x, out[i].y - quad[i].y) > 0.04 * diag) return null
    }
    if (!isConvex(out)) return null
    // a corner a little outside the frame (page leaving it) is clamped to it
    return clampToFrame(out, ImageSize(w, h))
}

private fun unitLine(a: Point, b: Point): SideLine {
    val l = hypot(b.x - a.x, b.y - a.y)
    return SideLine(a.x, a.y, (b.x - a.x) / l, (b.y - a.y) / l)
}

private const val POSITIONS = 24
private const val MIN_STEP = 3.0       // grey levels across 3 px for a step to count as an edge
private const val SHARPNESS = 0.6      // the 3 px step must be this share of the 6 px step (a shadow ramp is not)
private const val AGREE_PX = 1.5 // at 480 px; scaled with the frame like the step windows
private const val AGREE_SHARE = 0.6
private const val MAX_ANGLE_DEG = 4.0
private const val KEEP_PER_POSITION = 4 // strongest candidates kept per position (bounds the work on text)

private class Cand(val pos: Int, val s: Double, val mag: Double)

private fun snapSide(
    a: Point, b: Point, cx: Double, cy: Double, sample: (Double, Double) -> Double, w: Int, h: Int, searchPx: Double,
): SideLine? {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len = hypot(dx, dy)
    if (len < 16) return null
    val ux = dx / len
    val uy = dy / len
    var nx = -uy
    var ny = ux
    if (nx * ((a.x + b.x) / 2 - cx) + ny * ((a.y + b.y) / 2 - cy) < 0) { nx = -nx; ny = -ny } // outward
    // Edges are blurrier on bigger frames: the step windows and the along-side averaging grow with the frame (480 px = 1)
    val sc = max(1.0, min(w, h) / 480.0)
    val margin = searchPx + 4.5 * sc
    val step = 0.5 * sc
    val m = (2 * searchPx / step).roundToInt() + 1
    // profile index k <-> offset s = -searchPx + k * step, and a 4 px margin each side for the wide step
    val extra = 8
    val total = m + 2 * extra

    fun avg3(bx: Double, by: Double, s: Double) =
        (sample(bx + nx * s - ux * sc, by + ny * s - uy * sc) + sample(bx + nx * s, by + ny * s) +
            sample(bx + nx * s + ux * sc, by + ny * s + uy * sc)) / 3
    // What the paper looks like next to this side: median and spread of a strip well inside the mask line (past
    // anything printed near the edge). The edge we want has paper-like grey on its inside and something else outside.
    val strip = ArrayList<Double>()
    for (q in 0 until 12) {
        val t = 0.15 + 0.7 * (q + 0.5) / 12
        for (dpt in 0 until 4) {
            val sd = -(searchPx + 6 * sc + dpt * 3.0 * sc)
            strip += sample(a.x + dx * t + nx * sd, a.y + dy * t + ny * sd)
        }
    }
    strip.sort()
    val ref = strip[strip.size / 2]
    val mad = strip.map { abs(it - ref) }.sorted()[strip.size / 2]
    val paperTol = max(6.0, 4 * mad)
    val bases = ArrayList<Point>()
    val profile = DoubleArray(total)
    val d = DoubleArray(total)
    val hits = ArrayList<List<Pair<Double, Double>>>() // per position: (s, signed step) of local maxima of |step|
    for (k in 0 until POSITIONS) {
        val t = 0.08 + 0.84 * (k + 0.5) / POSITIONS
        val bx = a.x + dx * t
        val by = a.y + dy * t
        // positions too near the frame edge have no room to look (a page on the border keeps its mask line)
        if (bx + nx * margin !in 0.0..w.toDouble() || bx - nx * margin !in 0.0..w.toDouble() ||
            by + ny * margin !in 0.0..h.toDouble() || by - ny * margin !in 0.0..h.toDouble()) continue
        for (j in 0 until total) {
            val s = -searchPx - 4.0 * sc + j * step
            // average of 3 samples along the side, against noise
            profile[j] = avg3(bx, by, s)
        }
        // signed step, positive when the picture gets darker going outwards: I(s - 1.5) - I(s + 1.5)
        val r = 3
        val wide = 6
        val steps = ArrayList<Pair<Double, Double>>()
        for (j in extra until extra + m) {
            d[j] = profile[j - r] - profile[j + r]
        }
        var lastHi = -1
        for (j in extra until extra + m) {
            val v = d[j]
            val av = abs(v)
            if (av < MIN_STEP) continue
            val left = if (j > extra) abs(d[j - 1]) else 0.0
            val right = if (j < extra + m - 1) abs(d[j + 1]) else 0.0
            if (av < left || av <= right) continue
            val widev = abs(profile[j - wide] - profile[j + wide])
            if (av < SHARPNESS * widev) continue
            // The 3 px step of a sharp edge is a plateau: its middle is the edge (its end would sit outside it)
            var lo = j; var hi = j
            while (lo > extra && d[lo - 1] * v > 0 && abs(d[lo - 1]) >= 0.8 * av) lo--
            while (hi < extra + m - 1 && d[hi + 1] * v > 0 && abs(d[hi + 1]) >= 0.8 * av) hi++
            if (lo <= lastHi) continue
            lastHi = hi
            val sPos = -searchPx + ((lo + hi) / 2.0 - extra) * step
            // paper-like inside, and an outside that is not paper (a printed line or text stroke has paper outside it too)
            val inside = avg3(bx, by, sPos - 2.5 * sc)
            val out1 = avg3(bx, by, sPos + 3.5 * sc)
            val out2 = avg3(bx, by, sPos + 5.5 * sc) // beyond a thin line or stroke the paper shows again
            if (abs(inside - ref) > paperTol || abs(out1 - ref) < 0.4 * av || abs(out2 - ref) < 0.4 * av) continue
            // The mask errs inward, so a real edge lies at or outside the mask line. One clearly inside it (a printed
            // band along the paper edge, a border) must have the same grey outside it as beyond the mask line: a table
            // reaching up to the edge does, a band between the mask line and the edge does not.
            if (sPos < -2.0 * sc && abs(out1 - avg3(bx, by, 3.5 * sc)) > max(6.0, 0.1 * av)) continue
            steps += Pair(sPos, v)
        }
        steps.sortByDescending { abs(it.second) }
        bases += Point(bx, by)
        hits += steps.take(KEEP_PER_POSITION)
    }
    val n = hits.size
    if (n < POSITIONS / 2) return null
    // Edge direction: bright paper inside (darker outside) or the other way. Each is tried, one direction along the
    // whole side. Among the lines most positions agree on, the outermost wins: candidates already have paper-like
    // grey inside and non-paper outside, which removes table edges, shadows, printed borders and text.
    val u = DoubleArray(n) { (bases[it].x - a.x) * ux + (bases[it].y - a.y) * uy }
    val uMid = (u.first() + u.last()) / 2
    val mid = Point(a.x + ux * uMid, a.y + uy * uMid)
    val tries = listOf(1, -1).mapNotNull { sign ->
        val cands = ArrayList<Cand>()
        for ((i, h2) in hits.withIndex()) for (c in h2) if (c.second * sign > 0) cands += Cand(i, c.first, abs(c.second))
        if (cands.isEmpty()) null else snapDirection(cands, u, uMid, mid, nx, ny, ux, uy, len, sc, n)
    }
    val top = tries.maxOfOrNull { it.support } ?: return null
    return tries.filter { it.support >= top - SUPPORT_SLACK }.maxByOrNull { it.s0 }?.line
}

private const val SUPPORT_SLACK = 2

private class Hyp(val s0: Double, val slope: Double, val support: Int)

private class Snap(val support: Int, val s0: Double, val line: SideLine)

/** Best line for the candidates of one edge direction, or null. One vote per position (its strongest candidate near the line). */
private fun snapDirection(
    cands: List<Cand>, u: DoubleArray, uMid: Double, mid: Point,
    nx: Double, ny: Double, ux: Double, uy: Double, len: Double, sc: Double, n: Int,
): Snap? {
    val byPos = (0 until n).map { i -> cands.filter { it.pos == i } }
    val need = Math.ceil(AGREE_SHARE * n).toInt()
    val maxSlope = Math.tan(Math.toRadians(MAX_ANGLE_DEG))
    val tol = AGREE_PX * sc
    fun support(s0: Double, slope: Double): Int {
        var c = 0
        for (q in 0 until n) { val e = s0 + slope * (u[q] - uMid); if (byPos[q].any { abs(it.s - e) <= tol }) c++ }
        return c
    }
    // Hypotheses: lines s = s0 + slope * (u - uMid) through two candidates of different positions
    val valid = ArrayList<Hyp>()
    for (i in 0 until n) for (c1 in byPos[i]) for (j in i + 1 until n) {
        if (u[j] - u[i] < len * 0.2) continue
        for (c2 in byPos[j]) {
            val slope = (c2.s - c1.s) / (u[j] - u[i])
            if (abs(slope) > maxSlope) continue
            val s0 = c1.s + slope * (uMid - u[i])
            val sup = support(s0, slope)
            if (sup >= need) valid += Hyp(s0, slope, sup)
        }
    }
    val top = valid.maxOfOrNull { it.support } ?: return null
    val hyp = valid.filter { it.support >= top - SUPPORT_SLACK }.maxByOrNull { it.s0 }!!
    // Refit on the inliers (the strongest candidate within tolerance at each position), twice
    var s0 = hyp.s0
    var slope = hyp.slope
    var inl: List<Point> = emptyList()
    repeat(2) {
        inl = (0 until n).mapNotNull { q ->
            val e = s0 + slope * (u[q] - uMid)
            val c = byPos[q].filter { abs(it.s - e) <= tol }.maxByOrNull { it.mag }
            if (c != null) Point(mid.x + ux * (u[q] - uMid) + nx * c.s, mid.y + uy * (u[q] - uMid) + ny * c.s) else null
        }
        if (inl.size < need) return null
        val l = fit(inl)
        val along = l.dx * ux + l.dy * uy
        if (abs(along) < 1e-6) return null
        slope = (l.dx * nx + l.dy * ny) / along
        s0 = ((l.px - mid.x) * nx + (l.py - mid.y) * ny) - slope * ((l.px - mid.x) * ux + (l.py - mid.y) * uy)
    }
    if (abs(slope) > maxSlope) return null
    return Snap(hyp.support, s0, fit(inl))
}
