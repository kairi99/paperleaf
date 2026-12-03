// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

class FrameAnalysisTest {
    private class FakeFrame : AutoCloseable {
        var closed = false
        override fun close() { closed = true }
    }

    @Test fun frameClosesWhenDetectionFails() {
        val frame = FakeFrame(); var error: Exception? = null
        val result = analyzeFrame(frame, { throw IllegalStateException("bad frame") }, { error = it })
        assertThat(result).isNull()
        assertThat(frame.closed).isTrue()
        assertThat(error).hasMessage("bad frame")
    }

    @Test fun frameClosesAfterSuccess() {
        val frame = FakeFrame(); val expected = DetectionResult(null, 1, 2)
        assertThat(analyzeFrame(frame, { expected }, { throw it })).isEqualTo(expected)
        assertThat(frame.closed).isTrue()
    }

    // Extra: the brief says cancellation is rethrown, not passed to onError, and the frame still closes.
    @Test fun cancellationIsRethrownAndFrameCloses() {
        val frame = FakeFrame(); var error: Exception? = null
        assertThatThrownBy { analyzeFrame(frame, { throw CancellationException("stop") }, { error = it }) }
            .isInstanceOf(CancellationException::class.java)
        assertThat(frame.closed).isTrue()
        assertThat(error).isNull()
    }
}
