// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.capture.ShownOutline
import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Steadies the outline that is drawn (display only: auto-capture and the captured quad use the raw results).
 * A 1-euro filter on each corner coordinate: the cutoff rises with the speed, so a still page is smoothed hard
 * (detection jitter of a pixel or two disappears) and a moving page is followed almost at once.
 * Units are the quad's own (relative 0-1 corners; 1 px at 640 wide is 0.0016). Starts again from the raw quad
 * when the outline was hidden ([filter] got null) or jumped more than [jumpDistance] from where it was.
 *
 * It sits in front of the on-screen glide (CameraBinding.nextOutline, [OUTLINE_GLIDE_MS] long): the glide
 * covers the time between two results, this removes the jitter between them. [beta] is high enough that a real
 * move passes almost whole at its first result, so the two do not add up to a visible lag (see OutlineFilterTest).
 */
class OutlineFilter(
    private val clock: () -> Long,
    private val minCutoffHz: Double = 0.3,
    private val beta: Double = 100.0,
    private val derivativeCutoffHz: Double = 1.0,
    private val jumpDistance: Double = ShownOutline.AGREE_MOVE,
) {
    private var out: DoubleArray? = null // x0 y0 ... x3 y3, the last output
    private var slope = DoubleArray(8)   // low-passed speed per coordinate, units per second
    private var lastMs = 0L

    /** The quad to draw for [quad] (null: nothing shown, the filter forgets its state). */
    fun filter(quad: Quad?): Quad? {
        val now = clock()
        if (quad == null) { reset(); return null }
        if (!toArray(quad).all { it.isFinite() }) { reset(); return quad } // never keep NaN in the state
        val prev = out
        if (prev == null) return start(quad, now)
        val raw = toArray(alignCorners(fromArray(prev), quad))
        if ((0 until 4).maxOf { hypot(raw[2 * it] - prev[2 * it], raw[2 * it + 1] - prev[2 * it + 1]) } > jumpDistance) return start(quad, now)
        val dt = max(now - lastMs, 1L) / 1000.0
        lastMs = now
        for (i in 0 until 8) {
            val speed = (raw[i] - prev[i]) / dt
            slope[i] += alpha(derivativeCutoffHz, dt) * (speed - slope[i])
            prev[i] += alpha(minCutoffHz + beta * abs(slope[i]), dt) * (raw[i] - prev[i])
        }
        return fromArray(prev)
    }

    fun reset() { out = null }

    private fun start(quad: Quad, now: Long): Quad {
        out = toArray(quad)
        slope = DoubleArray(8)
        lastMs = now
        return quad
    }

    private fun alpha(cutoffHz: Double, dt: Double): Double {
        val tau = 1.0 / (2 * PI * cutoffHz)
        return 1.0 / (1.0 + tau / dt)
    }

    private fun toArray(q: Quad) = doubleArrayOf(
        q.topLeft.x, q.topLeft.y, q.topRight.x, q.topRight.y, q.bottomRight.x, q.bottomRight.y, q.bottomLeft.x, q.bottomLeft.y,
    )

    private fun fromArray(a: DoubleArray) = Quad(Point(a[0], a[1]), Point(a[2], a[3]), Point(a[4], a[5]), Point(a[6], a[7]))
}

/** Length of the on-screen glide to each new outline, in ms (one result interval at about 9 results a second). */
const val OUTLINE_GLIDE_MS = 110
