/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
// Modified for this project in 2026: adapted from FairScan's QuadStabilizer (commit 23870bd). Corners are
// now relative (0-1) so the limit is 0.03 of the image instead of 20 pixels; the limit and the number of
// steady results are constructor parameters; lerp helpers removed.
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.norm

/** Returns a quad only after [framesNeeded] results in a row where no corner moved [maxMove] or more. */
class QuadStabilizer(private val maxMove: Double = 0.03, private val framesNeeded: Int = 3) {

    private var stableCount = 0
    private var previous: Quad? = null

    fun update(quad: Quad?): Quad? {
        val last = previous
        previous = quad

        if (quad == null) {
            stableCount = 0
            return null
        }
        stableCount = if (last != null && last.maxCornerDistanceTo(quad) < maxMove) stableCount + 1 else 1
        return if (stableCount >= framesNeeded) quad else null
    }
}

private fun Quad.maxCornerDistanceTo(other: Quad): Double = maxOf(
    norm(topLeft, other.topLeft),
    norm(topRight, other.topRight),
    norm(bottomRight, other.bottomRight),
    norm(bottomLeft, other.bottomLeft),
)
