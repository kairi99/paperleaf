// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class CornerRulesTest {
    private fun band(h: Double) = listOf(0.0, 0.0, 1.0, 0.0, 1.0, h, 0.0, h)

    @Test fun squareAccepted() {
        assertThat(cornersValid(WHOLE_PHOTO)).isTrue()
        assertThat(cornersValid(listOf(0.1, 0.1, 0.9, 0.15, 0.85, 0.9, 0.12, 0.8))).isTrue()
    }

    @Test fun crossedCornersRejected() {
        assertThat(cornersValid(listOf(0.0, 0.0, 1.0, 1.0, 1.0, 0.0, 0.0, 1.0))).isFalse() // bow tie
        assertThat(cornersValid(listOf(0.0, 0.0, 1.0, 0.0, 0.2, 0.2, 0.0, 1.0))).isFalse() // dented in
    }

    @Test fun mirroredCornersRejected() {
        assertThat(cornersValid(listOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0))).isFalse() // left and right swapped
        assertThat(cornersValid(listOf(0.0, 1.0, 1.0, 1.0, 1.0, 0.0, 0.0, 0.0))).isFalse() // top and bottom swapped
        val saved = listOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        assertThat(startCorners(saved)).isEqualTo(WHOLE_PHOTO)
        assertThat(resetCorners(saved, saved)).isEqualTo(WHOLE_PHOTO)
    }

    @Test fun outOfBoundsRejected() {
        assertThat(cornersValid(listOf(-0.1, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0))).isFalse()
        assertThat(cornersValid(listOf(0.0, 0.0, 1.1, 0.0, 1.0, 1.0, 0.0, 1.0))).isFalse()
        assertThat(cornersValid(listOf(0.0, 0.0, 1.0))).isFalse()
        assertThat(cornersValid(List(8) { Double.NaN })).isFalse()
    }

    @Test fun tinyQuadRejected() {
        assertThat(cornersArea(band(0.019))).isEqualTo(0.019, org.assertj.core.data.Offset.offset(1e-12))
        assertThat(cornersValid(band(0.019))).isFalse() // 1.9%
        assertThat(cornersValid(band(0.021))).isTrue() // 2.1%
    }

    @Test fun areaIsShoelaceOnRelativeCoordinates() {
        assertThat(cornersArea(WHOLE_PHOTO)).isEqualTo(1.0)
        assertThat(cornersArea(listOf(0.0, 0.0, 0.5, 0.0, 0.5, 0.5, 0.0, 0.5))).isEqualTo(0.25)
        assertThat(cornersArea(listOf(0.0, 0.0, 0.0, 0.5, 0.5, 0.5, 0.5, 0.0))).isEqualTo(0.25) // other winding
    }

    @Test fun moveEdgeMovesTwoCorners() {
        val c = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
        val m = moveEdge(c, 0, 0.0, 0.2)
        assertThat(m).containsExactly(0.1, 0.30000000000000004, 0.9, 0.30000000000000004, 0.9, 0.9, 0.1, 0.9)
        val right = moveEdge(c, 1, 0.5, 0.0) // stops at the photo's edge, keeping the edge straight
        assertThat(right[2]).isEqualTo(1.0 - 0.0 - 0.0, org.assertj.core.data.Offset.offset(1e-12))
        assertThat(right[4]).isEqualTo(1.0, org.assertj.core.data.Offset.offset(1e-12))
        assertThat(right[0]).isEqualTo(0.1)
    }

    @Test fun nudgeClampsAtEdge() {
        val n = nudge(WHOLE_PHOTO, 2, 0.01, 0.01)
        assertThat(n[4]).isEqualTo(1.0); assertThat(n[5]).isEqualTo(1.0)
        assertThat(nudge(WHOLE_PHOTO, 0, -0.5, -0.5).take(2)).containsExactly(0.0, 0.0)
        assertThat(nudge(WHOLE_PHOTO, 0, 0.01, 0.0)[0]).isEqualTo(0.01)
    }

    @Test fun resetUsesWholeImageWithoutDetection() {
        assertThat(resetCorners(null, null)).isEqualTo(WHOLE_PHOTO)
        assertThat(startCorners(null)).isEqualTo(WHOLE_PHOTO)
    }

    @Test fun resetUsesDetectedCorners() {
        val detected = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
        val saved = listOf(0.2, 0.2, 0.8, 0.2, 0.8, 0.8, 0.2, 0.8)
        assertThat(resetCorners(detected, saved)).isEqualTo(detected)
        assertThat(startCorners(saved)).isEqualTo(saved)
    }

    @Test fun stage1PageResetsToSavedCorners() {
        val saved = listOf(0.2, 0.2, 0.8, 0.2, 0.8, 0.8, 0.2, 0.8)
        assertThat(resetCorners(null, saved)).isEqualTo(saved)
        assertThat(resetCorners(null, listOf(0.0, 0.0, 1.0, 1.0, 1.0, 0.0, 0.0, 1.0))).isEqualTo(WHOLE_PHOTO) // invalid saved
    }
}
