// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad

/** Blends two quads corner by corner. [fraction] is limited to 0-1 and gives exactly [from] at 0 and [to] at 1. */
fun lerpQuad(from: Quad, to: Quad, fraction: Double): Quad {
    require(!fraction.isNaN()) { "fraction must not be NaN" }
    val f = fraction.coerceIn(0.0, 1.0)
    fun mix(a: Double, b: Double) = a * (1.0 - f) + b * f // exact at 0 and 1, unlike a + (b - a) * f
    fun mix(a: Point, b: Point) = Point(mix(a.x, b.x), mix(a.y, b.y))
    return Quad(mix(from.topLeft, to.topLeft), mix(from.topRight, to.topRight), mix(from.bottomRight, to.bottomRight), mix(from.bottomLeft, to.bottomLeft))
}

/**
 * Returns [to] with its corners renamed (turned around the page, never reversed) so each one is as close as
 * possible to the same-named corner of [from]. Needed because createQuad names corners by angle, so a turning
 * page can swap the names. Only for drawing a smooth move: the names no longer say which way the page is
 * turned, so never use the result to crop or save.
 */
fun alignCorners(from: Quad, to: Quad): Quad {
    val a = listOf(from.topLeft, from.topRight, from.bottomRight, from.bottomLeft)
    val b = listOf(to.topLeft, to.topRight, to.bottomRight, to.bottomLeft)
    fun cost(shift: Int) = (0..3).sumOf { i ->
        val dx = a[i].x - b[(i + shift) % 4].x
        val dy = a[i].y - b[(i + shift) % 4].y
        dx * dx + dy * dy
    }
    val costs = (0..3).map(::cost)
    val best = costs.min()
    val shift = if (costs[0] == best) 0 else costs.indexOf(best) // a tie keeps the original names
    return Quad(b[shift], b[(1 + shift) % 4], b[(2 + shift) % 4], b[(3 + shift) % 4])
}

/** Everything that decides whether two outlines share coordinates: frame size, rotation and view size. */
data class OutlineSpace(val frameWidth: Int, val frameHeight: Int, val rotationDegrees: Int, val viewWidth: Int, val viewHeight: Int)

/** What the screen does with a new result. */
sealed interface OutlineStep {
    /** Remove the outline now. */
    data object Hide : OutlineStep
    /** Draw the new outline at once. */
    data object ShowNow : OutlineStep
    /** Move from [from] to [to] (view pixels; [to] has aligned corner names). */
    data class Move(val from: Quad, val to: Quad) : OutlineStep
}

/**
 * Chooses the step for a new outline [target] (view pixels, in [targetSpace]). [onScreen] is where the outline
 * is drawn right now, in [onScreenSpace], or null when none is shown.
 */
fun planOutline(onScreen: Quad?, onScreenSpace: OutlineSpace?, target: Quad?, targetSpace: OutlineSpace): OutlineStep = when {
    target == null -> OutlineStep.Hide
    onScreen == null || onScreenSpace != targetSpace -> OutlineStep.ShowNow
    else -> OutlineStep.Move(onScreen, alignCorners(onScreen, target))
}
