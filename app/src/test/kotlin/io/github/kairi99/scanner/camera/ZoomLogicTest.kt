// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import java.util.Locale
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class ZoomLogicTest {
    @Test fun clampsToCameraAndCap() {
        assertThat(clampZoom(0.5f, 1f, 8f)).isEqualTo(1f)
        assertThat(clampZoom(6f, 1f, 8f)).isEqualTo(4f)
        assertThat(clampZoom(6f, 1f, 3f)).isEqualTo(3f)
        assertThat(clampZoom(2.5f, 1f, 8f)).isEqualTo(2.5f)
        assertThat(clampZoom(2f, 1f, 1f)).isEqualTo(1f)
    }

    @Test fun toggleSwitchesBetweenOneAndTwo() {
        assertThat(toggleZoom(1f, 8f)).isEqualTo(2f)
        assertThat(toggleZoom(1.2f, 8f)).isEqualTo(2f)
        assertThat(toggleZoom(2f, 8f)).isEqualTo(1f)
        assertThat(toggleZoom(3.7f, 8f)).isEqualTo(1f)
        assertThat(toggleZoom(1f, 1.6f)).isEqualTo(1.6f)
    }

    @Test fun formats() {
        assertThat(formatZoom(1f, Locale.US)).isEqualTo("1×")
        assertThat(formatZoom(2.001f, Locale.US)).isEqualTo("2×")
        assertThat(formatZoom(1.6f, Locale.US)).isEqualTo("1.6×")
        assertThat(formatZoom(1.64f, Locale("es"))).isEqualTo("1,6×")
        assertThat(zoomNumber(4f, Locale.US)).isEqualTo("4")
    }

    @Test fun zoomOnlyWhenCameraCan() {
        assertThat(canZoom(1f)).isFalse()
        assertThat(canZoom(4f)).isTrue()
    }
}
