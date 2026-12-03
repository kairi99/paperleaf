// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import kotlin.math.abs

/**
 * Rules for the Adjust corners screen. Corners are 8 relative values (0 to 1) of the upright photo: x0,y0 (top left),
 * top right, bottom right, bottom left. Plain Kotlin, so they run on the PC.
 */
val WHOLE_PHOTO: List<Double> = listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0)

private const val MIN_AREA = 0.02

/** The shoelace area of the corners, as a fraction of the photo (always positive). */
fun cornersArea(c: List<Double>): Double {
    var sum = 0.0
    for (i in 0 until 4) { val j = (i + 1) % 4; sum += c[2 * i] * c[2 * j + 1] - c[2 * j] * c[2 * i + 1] }
    return abs(sum) / 2
}

/** True only for 8 finite values in 0..1 that form a convex, non-crossing, not mirrored shape (TL, TR, BR, BL order) covering at least 2% of the photo. */
fun cornersValid(c: List<Double>): Boolean {
    if (c.size != 8 || c.any { !it.isFinite() || it < 0.0 || it > 1.0 }) return false
    // TL, TR, BR, BL with y down turns clockwise (every turn >= 0). A bow tie turns both ways; a mirrored shape turns the other way.
    val turns = (0 until 4).map { i ->
        val a = (i + 1) % 4; val b = (i + 2) % 4
        (c[2 * a] - c[2 * i]) * (c[2 * b + 1] - c[2 * a + 1]) - (c[2 * a + 1] - c[2 * i + 1]) * (c[2 * b] - c[2 * a])
    }
    return turns.all { it >= 0.0 } && cornersArea(c) >= MIN_AREA
}

/** Moves corner [corner] (0 to 3) by ([dx], [dy]), stopping at the photo's edge. */
fun nudge(c: List<Double>, corner: Int, dx: Double, dy: Double): List<Double> = c.toMutableList().also {
    it[2 * corner] = (c[2 * corner] + dx).coerceIn(0.0, 1.0)
    it[2 * corner + 1] = (c[2 * corner + 1] + dy).coerceIn(0.0, 1.0)
}

/** Edge 0 top, 1 right, 2 bottom, 3 left: its two corners. */
fun edgeCorners(edge: Int) = edge to (edge + 1) % 4

/** Moves both corners of [edge] by the same amount, reduced so neither leaves the photo. */
fun moveEdge(c: List<Double>, edge: Int, dx: Double, dy: Double): List<Double> {
    val (a, b) = edgeCorners(edge)
    val ddx = dx.coerceIn(-minOf(c[2 * a], c[2 * b]), 1.0 - maxOf(c[2 * a], c[2 * b]))
    val ddy = dy.coerceIn(-minOf(c[2 * a + 1], c[2 * b + 1]), 1.0 - maxOf(c[2 * a + 1], c[2 * b + 1]))
    return c.toMutableList().also {
        for (k in listOf(a, b)) { it[2 * k] = c[2 * k] + ddx; it[2 * k + 1] = c[2 * k + 1] + ddy }
    }
}

/** Where the screen starts: the saved corners, or the whole photo when none are saved or they are not a valid shape. */
fun startCorners(saved: List<Double>?): List<Double> = saved?.takeIf { cornersValid(it) } ?: WHOLE_PHOTO

/**
 * Where Reset goes: the detected corners; for older pages (no detected corners) the saved ones; else the whole
 * photo. A shape that is not valid is skipped.
 */
fun resetCorners(detected: List<Double>?, saved: List<Double>?): List<Double> =
    listOf(detected, saved).firstOrNull { it != null && cornersValid(it) } ?: WHOLE_PHOTO
