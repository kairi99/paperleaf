// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.createQuad
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineMotionTest {
    private fun corners(q: Quad) = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
    private fun dist(a: Point, b: Point) = kotlin.math.hypot(a.x - b.x, a.y - b.y)
    private fun maxMove(a: Quad, b: Quad) = corners(a).zip(corners(b)).maxOf { (p, q) -> dist(p, q) }

    private val a = Quad(Point(0.0, 0.0), Point(10.0, 1.0), Point(11.0, 12.0), Point(-1.0, 10.0))
    private val b = Quad(Point(4.0, 2.0), Point(20.0, 3.0), Point(19.0, 30.0), Point(3.0, 28.0))

    @Test fun lerpIsExactAtEnds() {
        assertEquals(a, lerpQuad(a, b, 0.0))
        assertEquals(b, lerpQuad(a, b, 1.0))
        assertEquals(a, lerpQuad(a, b, -3.0))
        assertEquals(b, lerpQuad(a, b, 7.0))
    }

    @Test fun lerpHalfwayIsTheMiddle() {
        val m = lerpQuad(a, b, 0.5)
        assertEquals(Point(2.0, 1.0), m.topLeft)
        assertEquals(Point(15.0, 2.0), m.topRight)
        assertEquals(Point(15.0, 21.0), m.bottomRight)
        assertEquals(Point(1.0, 19.0), m.bottomLeft)
    }

    @Test fun lerpRejectsNaN() {
        assertThrows(IllegalArgumentException::class.java) { lerpQuad(a, b, Double.NaN) }
    }

    @Test fun alignKeepsMatchingNames() {
        assertEquals(b, alignCorners(a, b))
    }

    @Test fun alignUndoesEachShift() {
        val c = corners(b)
        for (shift in 1..3) {
            // `rotated` is b with its names moved on by `shift`; aligning to a (close to b) must undo that.
            val rotated = Quad(c[shift % 4], c[(1 + shift) % 4], c[(2 + shift) % 4], c[(3 + shift) % 4])
            val near = Quad(
                Point(5.0, 2.0), Point(19.0, 3.0), Point(19.0, 29.0), Point(3.0, 27.0)
            )
            assertEquals("shift $shift", b, alignCorners(near, rotated))
        }
    }

    @Test fun alignNeverReverses() {
        // A mirrored copy (reversed order) must not be "fixed" by reversing: only cyclic shifts are tried.
        val mirrored = Quad(b.topLeft, b.bottomLeft, b.bottomRight, b.topRight)
        val out = corners(alignCorners(a, mirrored))
        val m = corners(mirrored)
        assertTrue((0..3).any { s -> (0..3).all { i -> out[i] == m[(i + s) % 4] } })
    }

    @Test fun alignTieKeepsOriginalOrder() {
        // A square and a diamond turned 45 degrees: every from-corner is exactly as far from two diamond corners,
        // so all four shifts cost the same (4 * 2 = 8) and the original names must stay.
        val square = Quad(Point(-1.0, -1.0), Point(1.0, -1.0), Point(1.0, 1.0), Point(-1.0, 1.0))
        val diamond = Quad(Point(-2.0, 0.0), Point(0.0, -2.0), Point(2.0, 0.0), Point(0.0, 2.0))
        assertEquals(diamond, alignCorners(square, diamond))
    }

    @Test fun renamedCornersDoNotTwistTheOutline() {
        // A square turning from 44 to 46 degrees: a corner crosses the angle where createQuad starts counting.
        fun square(deg: Double) = createQuad((0..3).map { k ->
            val t = (deg - 135 + 90 * k) * PI / 180
            Point(200 + 100 * cos(t), 200 + 100 * sin(t))
        })
        val before = square(44.0)
        val after = square(46.0)
        // The names really changed: after.topLeft is where before.bottomLeft was.
        assertTrue(dist(after.topLeft, before.bottomLeft) < 10)
        assertTrue(dist(after.topLeft, before.topLeft) > 100)
        val pageMove = 10.0 // generously above the real movement of about 3.5 px

        assertTrue(maxMove(before, after) > 10 * pageMove)

        val aligned = alignCorners(before, after)
        assertTrue(maxMove(before, aligned) < pageMove)
        assertTrue(lerpQuad(before, aligned, 0.5).isConvex())
        assertEquals(setOf(after.topLeft, after.topRight, after.bottomRight, after.bottomLeft), corners(aligned).toSet())
    }

    // ---- planOutline ----

    private val space = OutlineSpace(640, 480, 90, 1080, 2000)

    @Test fun firstOutlineShowsAtOnce() {
        assertEquals(OutlineStep.ShowNow, planOutline(null, null, b, space))
    }

    @Test fun steadyResultMovesFromWhereItIsNow() {
        val step = planOutline(a, space, b, space) as OutlineStep.Move
        assertEquals(a, step.from)
        assertEquals(b, step.to)
    }

    @Test fun movesFromTheInterruptedPositionWithAlignedCorners() {
        val now = lerpQuad(a, b, 0.4) // an animation cut short
        val renamed = Quad(b.bottomLeft, b.topLeft, b.topRight, b.bottomRight)
        val step = planOutline(now, space, renamed, space) as OutlineStep.Move
        assertEquals(now, step.from)
        assertEquals(b, step.to)
    }

    @Test fun lostPageHides() {
        assertEquals(OutlineStep.Hide, planOutline(a, space, null, space))
        assertEquals(OutlineStep.Hide, planOutline(null, null, null, space))
    }

    @Test fun differentCoordinatesShowAtOnce() {
        for (other in listOf(
            space.copy(rotationDegrees = 0), space.copy(frameWidth = 600), space.copy(frameHeight = 400),
            space.copy(viewWidth = 1000), space.copy(viewHeight = 1900),
        )) assertEquals(other.toString(), OutlineStep.ShowNow, planOutline(a, space, b, other))
    }
}
