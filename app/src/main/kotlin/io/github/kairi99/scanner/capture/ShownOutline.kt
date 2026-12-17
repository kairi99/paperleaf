// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.norm

/**
 * Decides which outline the screen draws. This is deliberately looser than [AutoCapture], so the outline
 * follows a moving page. Corners are relative (0-1) positions, so distances are fractions of the frame.
 *
 * A result is shown when the previous result had a page and every corner moved at most [agreeMove] from it.
 * A jump (or a result after a miss) keeps the current outline until the next result agrees with it.
 * A miss, or a page that moved more than [agreeMove] from the previous page, counts towards hiding:
 * [missesToHide] of these in a row hide the outline, so a fast-moving page never leaves a stale outline.
 * An agreeing pair resets the count. A page right after a miss resets it only when every corner is within
 * [agreeMove] of the outline being shown (the outline stays as it is); otherwise it counts towards hiding.
 */
class ShownOutline(private val missesToHide: Int = 3, private val agreeMove: Double = AGREE_MOVE) {
    companion object {
        /** How far (share of the frame) every corner may move between two results that still count as the same page. */
        const val AGREE_MOVE = 0.08
    }


    private var shown: Quad? = null
    private var previous: Quad? = null
    private var misses = 0

    /** Returns the outline to draw, or null for none. */
    fun onResult(quad: Quad?): Quad? {
        val last = previous
        previous = quad
        if (quad == null) {
            if (++misses >= missesToHide) shown = null
        } else {
            val current = shown
            val agrees = if (last != null) last.maxCornerDistanceTo(quad) <= agreeMove
                else current != null && current.maxCornerDistanceTo(quad) <= agreeMove
            if (!agrees) {
                if (++misses >= missesToHide) shown = null
            } else {
                misses = 0
                if (last != null) shown = quad
            }
        }
        return shown
    }

    /** Forget everything; call when the camera restarts or binds again. */
    fun reset() {
        shown = null
        previous = null
        misses = 0
    }
}

internal fun Quad.corners() = listOf(topLeft, topRight, bottomRight, bottomLeft)

internal fun Quad.maxCornerDistanceTo(other: Quad): Double =
    corners().zip(other.corners()).maxOf { (a, b) -> norm(a, b) }
