// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class MoveBackTest {
    private fun rect(x0: Double, y0: Double, x1: Double, y1: Double) =
        Quad(Point(x0, y0), Point(x1, y0), Point(x1, y1), Point(x0, y1))

    /** A rectangle of the given area, 0.9 wide and centred, so every corner is far from the edges. */
    private fun withArea(area: Double): Quad {
        val h = area / 0.9
        return rect(0.05, (1 - h) / 2, 0.95, (1 + h) / 2)
    }

    @Test fun areaBoundaryIsMoreThan85Percent() {
        assertThat(shouldMoveBack(withArea(0.8499))).isFalse()
        assertThat(shouldMoveBack(withArea(0.8501))).isTrue()
    }

    @Test fun aSmallPageInTheMiddleIsFine() {
        assertThat(shouldMoveBack(rect(0.2, 0.2, 0.8, 0.8))).isFalse()
    }

    @Test fun cornerNearAnyEdgeMatchesTheAutoCaptureMargin() {
        // AutoCapture accepts corners from 0.02 to 0.98 inclusive, so exactly 0.02 is fine and just inside is not.
        assertThat(shouldMoveBack(rect(0.02, 0.3, 0.5, 0.7))).isFalse()
        assertThat(shouldMoveBack(rect(0.0199, 0.3, 0.5, 0.7))).isTrue()
        assertThat(shouldMoveBack(rect(0.3, 0.02, 0.5, 0.7))).isFalse()
        assertThat(shouldMoveBack(rect(0.3, 0.0199, 0.5, 0.7))).isTrue()
        assertThat(shouldMoveBack(rect(0.3, 0.3, 0.98, 0.7))).isFalse()
        assertThat(shouldMoveBack(rect(0.3, 0.3, 0.9801, 0.7))).isTrue()
        assertThat(shouldMoveBack(rect(0.3, 0.3, 0.5, 0.98))).isFalse()
        assertThat(shouldMoveBack(rect(0.3, 0.3, 0.5, 0.9801))).isTrue()
    }

    @Test fun tiltedPageUsesItsRealArea() {
        // A diamond with corners on the middle of each side covers 50%, with corners 0.5 from the edges.
        val diamond = Quad(Point(0.5, 0.1), Point(0.9, 0.5), Point(0.5, 0.9), Point(0.1, 0.5))
        assertThat(shouldMoveBack(diamond)).isFalse()
    }
}

class ShapeCheckTest {
    @Test fun sameShapeAfterRotationIsFine() {
        assertThat(shapesDiffer(1280, 960, 90, 640, 480, 90)).isFalse()
        assertThat(shapesDiffer(960, 1280, 0, 640, 480, 90)).isFalse() // already upright vs turned
    }

    @Test fun onePercentBoundary() {
        assertThat(shapesDiffer(1000, 1000, 0, 1009, 1000, 0)).isFalse()
        assertThat(shapesDiffer(1000, 1000, 0, 1011, 1000, 0)).isTrue()
    }

    @Test fun differentShapesAreReported() {
        assertThat(shapesDiffer(1920, 1080, 0, 640, 480, 0)).isTrue()
        assertThat(shapesDiffer(640, 480, 0, 640, 480, 90)).isTrue() // one turned, one not
    }
}
