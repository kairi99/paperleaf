// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class AutoCaptureTest {
    private var now = 0L
    private val ac = AutoCapture(clock = { now })

    private fun rect(l: Double, t: Double, r: Double, b: Double) =
        Quad(Point(l, t), Point(r, t), Point(r, b), Point(l, b))

    private val page = rect(0.125, 0.125, 0.875, 0.875)

    private fun at(t: Long, q: Quad?): AutoCaptureState { now = t; return ac.onResult(q) }

    /** Feeds [page] every 100 ms from 0 until Fire; returns the Fire time. */
    private fun holdUntilFire(q: Quad = page, from: Long = now): Long {
        var t = from
        while (at(t, q) != AutoCaptureState.Fire) { t += 100; check(t < from + 5000) }
        return t
    }

    @Test fun firesAfterOneSteadySecond() {
        assertThat(at(0, page)).isEqualTo(AutoCaptureState.Steadying(0f))
        assertThat(at(500, page)).isEqualTo(AutoCaptureState.Steadying(0.5f))
        assertThat(at(999, page)).isInstanceOf(AutoCaptureState.Steadying::class.java)
        assertThat(at(1000, page)).isEqualTo(AutoCaptureState.Fire)
    }

    @Test fun movementResetsTimer() {
        at(0, page)
        at(900, rect(0.125 + 0.03, 0.125, 0.875 + 0.03, 0.875)) // moved 0.03 >= 0.02
        assertThat(at(1000, page)).isEqualTo(AutoCaptureState.Searching) // moved again
        assertThat(at(1100, page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun smallMovementKeepsTimer() {
        at(0, page)
        assertThat(at(1000, rect(0.125 + 0.01, 0.125, 0.875 + 0.01, 0.875))).isEqualTo(AutoCaptureState.Fire)
    }

    @Test fun missResetsTimer() {
        at(0, page)
        assertThat(at(500, null)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(1000, page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun noSecondFireBeforeCaptured() {
        holdUntilFire()
        assertThat(at(now + 100, page)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(now + 5000, page)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(now + 5000, null)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(now + 5000, page)).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun samePageIsNotCapturedTwice() {
        holdUntilFire(); ac.onCaptured(page)
        for (t in 2000L..6000L step 250) assertThat(at(t, page)).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun manualCaptureStopsFiring() {
        at(0, page); at(500, page)
        ac.onCaptured(page)
        assertThat(at(1000, page)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(2500, page)).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun rearmsAfterPageLeaves() {
        holdUntilFire(); ac.onCaptured(page)
        at(2000, null)
        at(2600, null)
        assertThat(at(2700, page)).isEqualTo(AutoCaptureState.Steadying(0f))
        assertThat(at(3700, page)).isEqualTo(AutoCaptureState.Fire)
    }

    @Test fun gapOf599DoesNotRearmButGapOf600Does() {
        holdUntilFire(); ac.onCaptured(page)
        at(2000, null)
        assertThat(at(2599, page)).isEqualTo(AutoCaptureState.Searching)
        at(3000, null)
        assertThat(at(3600, page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun gapCountsAcrossSeveralMisses() {
        ac.onCaptured(page)
        at(0, null); at(300, null)
        assertThat(at(600, null)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(700, page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun rearmsWhenPageClearlyChanges() {
        holdUntilFire(); ac.onCaptured(page)
        val other = rect(0.125, 0.125, 0.5, 0.5) // IoU 0.25
        assertThat(at(2000, other)).isEqualTo(AutoCaptureState.Steadying(0f))
        assertThat(at(3000, other)).isEqualTo(AutoCaptureState.Fire)
    }

    @Test fun iouExactlyOnLimitDoesNotRearm() {
        val captured = rect(0.0 + 0.125, 0.125, 0.625, 0.625) // area 0.25
        ac.onCaptured(captured)
        // same height, width 0.4: contained in captured, IoU = 0.2/0.25 = 0.8
        val other = rect(0.125, 0.125, 0.525, 0.625)
        assertThat(quadIou(captured, other)).isEqualTo(0.8, org.assertj.core.data.Offset.offset(1e-12))
        val exact = AutoCapture({ now }, rearmChangeIou = quadIou(captured, other))
        exact.onCaptured(captured)
        now = 0; assertThat(exact.onResult(other)).isEqualTo(AutoCaptureState.Searching)
        now = 1500; assertThat(exact.onResult(other)).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun iouJustBelowLimitRearms() {
        val captured = rect(0.125, 0.125, 0.625, 0.625)
        ac.onCaptured(captured)
        val other = rect(0.125, 0.125, 0.5, 0.625) // IoU = 0.75
        assertThat(at(0, other)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun capturedWithoutOutlineNeedsTheGap() {
        ac.onCaptured(null)
        assertThat(at(0, page)).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(1500, rect(0.1, 0.1, 0.3, 0.3))).isEqualTo(AutoCaptureState.Searching)
        at(2000, null)
        assertThat(at(2600, page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun cutOffPageIsNotAutoCaptured() {
        assertThat(at(0, rect(0.0, 0.125, 0.875, 0.875))).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(1000, rect(0.125, 0.125, 0.875, 1.0))).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(2000, rect(0.125, 0.125, 0.99, 0.875))).isEqualTo(AutoCaptureState.Searching)
        assertThat(at(3000, rect(0.125, 0.015, 0.875, 0.875))).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun exactlyOnEdgeMarginQualifies() {
        val ac = AutoCapture({ now }, edgeMargin = 0.125)
        now = 0
        assertThat(ac.onResult(page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun tinyQuadIsNotAutoCaptured() {
        assertThat(at(0, rect(0.25, 0.25, 0.5, 0.5))).isEqualTo(AutoCaptureState.Searching) // area 0.0625
    }

    @Test fun exactlyOnMinAreaQualifies() {
        val ac = AutoCapture({ now }, minAreaFraction = 0.0625)
        now = 0
        assertThat(ac.onResult(rect(0.25, 0.25, 0.5, 0.5))).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun concaveQuadIsNotAutoCaptured() {
        val concave = Quad(Point(0.125, 0.125), Point(0.875, 0.125), Point(0.25, 0.25), Point(0.125, 0.875))
        assertThat(at(0, concave)).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun crossedQuadIsNotAutoCaptured() {
        val bowTie = Quad(Point(0.125, 0.125), Point(0.875, 0.875), Point(0.875, 0.125), Point(0.125, 0.875))
        assertThat(at(0, bowTie)).isEqualTo(AutoCaptureState.Searching)
    }

    @Test fun resetArmsAndClears() {
        holdUntilFire(); ac.onCaptured(page)
        ac.reset()
        assertThat(at(5000, page)).isEqualTo(AutoCaptureState.Steadying(0f))
        assertThat(at(6000, page)).isEqualTo(AutoCaptureState.Fire)
    }

    @Test fun resetAfterFireWithoutCaptureArms() {
        holdUntilFire()
        ac.reset()
        assertThat(at(5000, page)).isEqualTo(AutoCaptureState.Steadying(0f))
    }

    @Test fun clockGoingBackwardsStartsOver() {
        at(5000, page)
        assertThat(at(1000, page)).isEqualTo(AutoCaptureState.Steadying(0f))
        assertThat(at(2000, page)).isEqualTo(AutoCaptureState.Fire)
    }

    // IoU of convex quads
    @Test fun iouPartialOverlap() {
        assertThat(quadIou(rect(0.0, 0.0, 0.5, 0.5), rect(0.25, 0.0, 0.75, 0.5)))
            .isEqualTo(1.0 / 3.0, org.assertj.core.data.Offset.offset(1e-12))
    }

    @Test fun iouContained() {
        assertThat(quadIou(rect(0.0, 0.0, 0.5, 0.5), rect(0.0, 0.0, 0.25, 0.25)))
            .isEqualTo(0.25, org.assertj.core.data.Offset.offset(1e-12))
        assertThat(quadIou(rect(0.25, 0.25, 0.5, 0.5), rect(0.0, 0.0, 1.0, 1.0)))
            .isEqualTo(0.0625, org.assertj.core.data.Offset.offset(1e-12))
    }

    @Test fun iouDisjoint() {
        assertThat(quadIou(rect(0.0, 0.0, 0.25, 0.25), rect(0.5, 0.5, 0.75, 0.75))).isEqualTo(0.0)
    }

    @Test fun iouIdentical() {
        assertThat(quadIou(page, page)).isEqualTo(1.0, org.assertj.core.data.Offset.offset(1e-12))
    }
}
