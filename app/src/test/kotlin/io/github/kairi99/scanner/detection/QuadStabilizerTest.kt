// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class QuadStabilizerTest {
    // A page with corners at 0.2 and 0.8, moved right by dx
    private fun q(dx: Double) = Quad(
        Point(0.2 + dx, 0.2), Point(0.8 + dx, 0.2), Point(0.8 + dx, 0.8), Point(0.2 + dx, 0.8)
    )

    @Test fun needsThreeSteadyResults() {
        val s = QuadStabilizer()
        assertThat(s.update(q(0.0))).isNull()
        assertThat(s.update(q(0.01))).isNull()
        assertThat(s.update(q(0.02))).isEqualTo(q(0.02))
    }

    @Test fun largeMoveResetsStability() {
        val s = QuadStabilizer(); s.update(q(0.0)); s.update(q(0.0))
        assertThat(s.update(q(0.05))).isNull()
        assertThat(s.update(q(0.05))).isNull()
        assertThat(s.update(q(0.05))).isEqualTo(q(0.05))
    }

    @Test fun missingPageResetsStability() {
        val s = QuadStabilizer(); s.update(q(0.0)); s.update(q(0.0)); s.update(q(0.0))
        assertThat(s.update(null)).isNull()
        assertThat(s.update(q(0.0))).isNull()
    }
}
