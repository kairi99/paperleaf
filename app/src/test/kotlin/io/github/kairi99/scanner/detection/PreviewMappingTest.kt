// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Point
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test

class PreviewMappingTest {
    @Test fun rotatesPortraitFrame() {
        assertThat(mapToView(Point(0.0, 0.0), 640, 480, 90, 480, 640)).isEqualTo(Point(480.0, 0.0))
    }

    @Test fun fillCenterOffsetsCroppedFrame() {
        assertThat(mapToView(Point(0.0, 1.0), 640, 480, 90, 480, 800)).isEqualTo(Point(-60.0, 0.0))
    }

    @Test fun handlesOtherRotations() {
        assertThat(mapToView(Point(0.0, 0.0), 640, 480, 0, 640, 480)).isEqualTo(Point(0.0, 0.0))
        assertThat(mapToView(Point(0.0, 0.0), 640, 480, 180, 640, 480)).isEqualTo(Point(640.0, 480.0))
        assertThat(mapToView(Point(0.0, 0.0), 640, 480, 270, 480, 640)).isEqualTo(Point(0.0, 640.0))
    }

    // Extra: bad rotation or size must fail loudly.
    @Test fun rejectsInvalidInput() {
        val p = Point(0.5, 0.5)
        assertThatThrownBy { mapToView(p, 640, 480, 45, 480, 640) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { mapToView(p, 0, 480, 0, 480, 640) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { mapToView(p, 640, 480, 0, 480, -1) }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
