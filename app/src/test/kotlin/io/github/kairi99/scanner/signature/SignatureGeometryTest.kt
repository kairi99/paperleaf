// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class SignatureGeometryTest {
    private fun line(x0: Double, y0: Double, x1: Double, y1: Double, n: Int) =
        SignatureStroke((0..n).flatMap { val t = it / n.toDouble(); listOf(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t) })

    @Test fun denseStrokesStayInsideTheBoxInTheirRealShape() {
        val padAspect = 990.0 / 800
        val strokes = listOf(line(0.1, 0.8, 0.3, 0.2, 60), line(0.3, 0.2, 0.5, 0.8, 60), line(0.5, 0.8, 0.8, 0.3, 60), line(0.06, 0.7, 0.94, 0.7, 60))
        val sig = StoredSignature("s", 1, Ink.BLUE, padAspect, strokes)
        val box = listOf(0.6, 0.7, 0.9, 0.9) // ~290 x 240 px on a 1000 x 1400 page (box was 0.29 x 0.17)
        val g = signatureGeometry(box, sig, 1000, 1400)
        val xs = g.strokes.flatMap { it.points.filterIndexed { i, _ -> i % 2 == 0 } }
        val ys = g.strokes.flatMap { it.points.filterIndexed { i, _ -> i % 2 == 1 } }
        assertThat(xs.min()).isGreaterThanOrEqualTo(600f - 0.01f); assertThat(xs.max()).isLessThanOrEqualTo(900f + 0.01f)
        assertThat(ys.min()).isGreaterThanOrEqualTo(980f - 0.01f); assertThat(ys.max()).isLessThanOrEqualTo(1260f + 0.01f)
        val ratio = (xs.max() - xs.min()) / (ys.max() - ys.min()) // pad shape: x span 0.88 of width, y span 0.6 of height
        assertThat(ratio.toDouble()).isCloseTo(0.88 * padAspect / 0.6, org.assertj.core.data.Offset.offset(0.01))
    }

    @Test fun smoothingEndsAtTheMidpointOfTwoPoints() { // was (y[i-1] + x[i]) / 2: x leaked into y, so dense strokes spiked
        val q = smoothingStep(floatArrayOf(10f, 100f, 20f, 300f), 1)
        assertThat(q.toList()).containsExactly(10f, 100f, 15f, 200f)
    }
}
