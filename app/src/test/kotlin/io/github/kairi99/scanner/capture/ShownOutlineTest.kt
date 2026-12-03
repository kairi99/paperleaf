// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class ShownOutlineTest {
    private fun q(dx: Double) = Quad(
        Point(0.125 + dx, 0.125), Point(0.5 + dx, 0.125), Point(0.5 + dx, 0.5), Point(0.125 + dx, 0.5)
    )

    @Test fun followsMovingPage() {
        val s = ShownOutline()
        assertThat(s.onResult(q(0.0))).isNull() // first result has nothing to agree with
        var dx = 0.0
        repeat(5) {
            dx += 0.05
            assertThat(s.onResult(q(dx))).isEqualTo(q(dx))
        }
    }

    @Test fun exactlyOnAgreeMoveAgrees() {
        val s = ShownOutline(agreeMove = 0.25)
        s.onResult(q(0.0))
        assertThat(s.onResult(q(0.25))).isEqualTo(q(0.25))
    }

    @Test fun oneMissDoesNotHide() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
    }

    @Test fun secondMissStillShows() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        s.onResult(null)
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
    }

    @Test fun hidesAfterThreeMisses() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        s.onResult(null); s.onResult(null)
        assertThat(s.onResult(null)).isNull()
    }

    @Test fun missesMustBeInARow() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        s.onResult(null); s.onResult(null)
        s.onResult(q(0.0)) // result after a miss: not an agreeing pair, outline kept
        s.onResult(null); s.onResult(null)
        assertThat(s.onResult(q(0.0))).isEqualTo(q(0.0))
    }

    @Test fun jumpIsNotShownUntilConfirmed() {
        val s = ShownOutline(agreeMove = 0.25)
        s.onResult(q(0.0)); s.onResult(q(0.0))
        assertThat(s.onResult(q(0.5))).isEqualTo(q(0.0)) // jump: keep the old outline
        assertThat(s.onResult(q(0.5))).isEqualTo(q(0.5)) // confirmed
    }

    @Test fun jumpWithNothingShownShowsNothing() {
        val s = ShownOutline(agreeMove = 0.25)
        assertThat(s.onResult(q(0.0))).isNull()
        assertThat(s.onResult(q(0.5))).isNull()
        assertThat(s.onResult(q(0.5))).isEqualTo(q(0.5))
    }

    @Test fun newPageAfterHideNeedsAgreeingPair() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        repeat(3) { s.onResult(null) }
        assertThat(s.onResult(q(0.0))).isNull()
        assertThat(s.onResult(q(0.0))).isEqualTo(q(0.0))
    }

    @Test fun resetForgetsEverything() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        s.reset()
        assertThat(s.onResult(q(0.0))).isNull()
        assertThat(s.onResult(q(0.0))).isEqualTo(q(0.0))
    }

    @Test fun fastMovingPageHidesStaleOutline() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        assertThat(s.onResult(q(0.125))).isEqualTo(q(0.0))
        assertThat(s.onResult(q(0.25))).isEqualTo(q(0.0))
        assertThat(s.onResult(q(0.375))).isNull()
    }

    @Test fun twoDisagreementsThenAgreementShowsNewOutline() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        s.onResult(q(0.25)); s.onResult(q(0.5))
        assertThat(s.onResult(q(0.5))).isEqualTo(q(0.5))
        // the count was reset: two more disagreements still keep the outline
        s.onResult(q(0.75)); assertThat(s.onResult(q(0.0))).isEqualTo(q(0.5))
    }

    @Test fun disagreementThenMissCountsAsTwoInARow() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        s.onResult(q(0.5))
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
        assertThat(s.onResult(null)).isNull()
    }

    @Test fun missAndFarPageAlternatingHides() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
        assertThat(s.onResult(q(0.3))).isEqualTo(q(0.0))
        assertThat(s.onResult(null)).isNull()
    }

    @Test fun pageNearShownAfterMissKeepsOutline() {
        val s = ShownOutline()
        s.onResult(q(0.0)); s.onResult(q(0.0))
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
        assertThat(s.onResult(q(0.05))).isEqualTo(q(0.0)) // near: resets the count, outline unchanged
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
        assertThat(s.onResult(null)).isEqualTo(q(0.0))
    }

    @Test fun nothingShownThenFarPageThenAgreeingPageShowsIt() {
        val s = ShownOutline()
        assertThat(s.onResult(null)).isNull()
        assertThat(s.onResult(q(0.3))).isNull()
        assertThat(s.onResult(q(0.31))).isEqualTo(q(0.31))
    }
}
