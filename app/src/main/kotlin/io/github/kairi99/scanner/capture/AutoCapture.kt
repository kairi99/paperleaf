// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import kotlin.math.abs
import kotlin.math.min

sealed interface AutoCaptureState {
    data object Searching : AutoCaptureState
    /** [progress] goes from 0 to 1. */
    data class Steadying(val progress: Float) : AutoCaptureState
    data object Fire : AutoCaptureState
}

/**
 * Decides when to take the photo. Time comes from [clock] in milliseconds; no frame counts are used.
 *
 * Corners are relative positions (x is a fraction of the frame width, y of its height). Area share and IoU
 * are ratios, and scaling each axis by a constant leaves ratios of areas unchanged, so no frame aspect ratio
 * is needed (the brief's `frameAspect` parameter was left out on purpose). Move distances are in relative
 * units.
 *
 * A page result qualifies when its shape is convex and not self-crossing (every corner cross product has
 * the same sign and magnitude above [CROSS_TOLERANCE]), its area is at least [minAreaFraction], every corner
 * is at least [edgeMargin] inside every frame edge, and every corner moved less than [maxMove] from the
 * previous result. Steady for [steadyMs] gives one [AutoCaptureState.Fire]; after that it returns Searching
 * until [onCaptured] or [reset]. After a capture it stays quiet until no page was seen for [REARM_GAP_MS],
 * or a qualifying page has IoU below [rearmChangeIou] with the captured outline.
 */
class AutoCapture(
    private val clock: () -> Long,
    private val steadyMs: Long = 1000,
    private val maxMove: Double = 0.02,
    private val minAreaFraction: Double = 0.10,
    private val edgeMargin: Double = 0.02,
    private val rearmChangeIou: Double = 0.80,
) {
    private var armed = true
    private var awaitingCapture = false
    private var captured: Quad? = null
    private var previous: Quad? = null
    private var steadySince: Long? = null
    private var missingSince: Long? = null
    private var lastNow = Long.MIN_VALUE

    fun onResult(quad: Quad?): AutoCaptureState {
        val now = clock()
        if (now < lastNow) { // clock went backwards: start over, never fire on a stale timer
            previous = null; steadySince = null; missingSince = null
        }
        lastNow = now
        if (awaitingCapture) return AutoCaptureState.Searching

        val gapStart = missingSince
        if (gapStart != null && now - gapStart >= REARM_GAP_MS) armed = true
        if (quad == null) {
            previous = null; steadySince = null
            if (missingSince == null) missingSince = now
            return AutoCaptureState.Searching
        }
        missingSince = null

        val ok = qualifies(quad, previous)
        previous = quad
        if (ok && !armed) {
            val c = captured
            if (c != null && quadIou(c, quad) < rearmChangeIou) armed = true
        }
        if (!ok || !armed) {
            steadySince = null
            return AutoCaptureState.Searching
        }
        val start = steadySince ?: now.also { steadySince = it }
        val held = now - start
        if (held >= steadyMs) {
            awaitingCapture = true
            return AutoCaptureState.Fire
        }
        return AutoCaptureState.Steadying(min(1.0, held.toDouble() / steadyMs).toFloat())
    }

    /** Call after every capture, automatic or manual, with the outline used (null if none was found). */
    fun onCaptured(quad: Quad?) {
        awaitingCapture = false
        armed = false
        captured = quad
        previous = null; steadySince = null; missingSince = null
    }

    /** Clears everything and arms; call when switching to Auto or when the camera binds again. */
    fun reset() {
        awaitingCapture = false
        armed = true
        captured = null
        previous = null; steadySince = null; missingSince = null
        lastNow = Long.MIN_VALUE
    }

    private fun qualifies(q: Quad, last: Quad?): Boolean {
        val pts = q.corners()
        return isSimpleConvex(pts) &&
            abs(area(pts)) >= minAreaFraction &&
            pts.all { it.x in edgeMargin..(1 - edgeMargin) && it.y in edgeMargin..(1 - edgeMargin) } &&
            (last == null || last.maxCornerDistanceTo(q) < maxMove)
    }

    private companion object {
        const val REARM_GAP_MS = 600L
    }
}

/** Cross products of consecutive edges smaller than this (in relative units squared) count as zero. */
private const val CROSS_TOLERANCE = 1e-9

private fun cross(a: Point, b: Point, c: Point) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

private fun isSimpleConvex(p: List<Point>): Boolean {
    val c = p.indices.map { cross(p[it], p[(it + 1) % 4], p[(it + 2) % 4]) }
    return c.all { it > CROSS_TOLERANCE } || c.all { it < -CROSS_TOLERANCE }
}

/** Signed shoelace area. */
internal fun area(p: List<Point>): Double =
    p.indices.sumOf { p[it].x * p[(it + 1) % p.size].y - p[(it + 1) % p.size].x * p[it].y } / 2

/** Exact IoU of two convex quads, by clipping one polygon with the other's edges. */
internal fun quadIou(a: Quad, b: Quad): Double {
    val pa = a.corners().let { if (area(it) < 0) it.reversed() else it }
    val pb = b.corners().let { if (area(it) < 0) it.reversed() else it }
    var inter = pa
    for (i in pb.indices) {
        val e1 = pb[i]; val e2 = pb[(i + 1) % pb.size]
        val input = inter
        inter = emptyList()
        for (j in input.indices) {
            val cur = input[j]; val nxt = input[(j + 1) % input.size]
            val curIn = cross(e1, e2, cur) >= 0; val nxtIn = cross(e1, e2, nxt) >= 0
            if (curIn != nxtIn) {
                val dc = cross(e1, e2, cur); val dn = cross(e1, e2, nxt)
                val t = dc / (dc - dn)
                inter = inter + Point(cur.x + t * (nxt.x - cur.x), cur.y + t * (nxt.y - cur.y))
            }
            if (nxtIn) inter = inter + nxt
        }
        if (inter.isEmpty()) return 0.0
    }
    val i = if (inter.size < 3) 0.0 else abs(area(inter))
    val union = abs(area(pa)) + abs(area(pb)) - i
    return if (union <= 0) 0.0 else i / union
}
