// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class DetectionResultTest {
    @Test fun prepareTimeDefaultsToZero() {
        assertThat(DetectionResult(null, 1, 2).prepareMs).isEqualTo(0L)
        assertThat(DetectionResult(null, 5, 9, 3).prepareMs).isEqualTo(3L)
    }
}
