// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import java.util.Random

class OutlineFilterTest {
    private val px = 1.0 / 640 // one pixel of a 640 px wide frame, in relative units
    private val interval = 110L // one detection result at about 9 a second

    private var now = 0L
    private fun filter() = OutlineFilter({ now })

    private fun q(dx: Double = 0.0, dy: Double = 0.0) = Quad(
        Point(0.125 + dx, 0.125 + dy), Point(0.625 + dx, 0.125 + dy), Point(0.625 + dx, 0.625 + dy), Point(0.125 + dx, 0.625 + dy),
    )

    /** What the screen does with each result: glide from where the outline is now to the new one in OUTLINE_GLIDE_MS. */
    private class Display {
        var from: Quad? = null; var to: Quad? = null; var start = 0L
        fun at(t: Long): Quad? { val f = from ?: return null; return lerpQuad(f, to!!, ((t - start).toDouble() / OUTLINE_GLIDE_MS).coerceIn(0.0, 1.0)) }
        fun onResult(t: Long, target: Quad) { from = at(t) ?: target; to = target; start = t }
    }

    @Test fun filterStillWhenJitterUnderOnePixel() {
        val f = filter()
        val rng = Random(5)
        val outs = ArrayList<Quad>()
        for (i in 0 until 60) {
            // a still page: every corner wobbles by one pixel peak to peak (alternating, plus noise)
            val j = if (i % 2 == 0) 0.25 * px else -0.25 * px
            val noise = (rng.nextDouble() - 0.5) * 0.5 * px
            outs += f.filter(q(j + noise, -j + noise))!!
            now += interval
        }
        val settled = outs.drop(10).map { it.topLeft.x }
        println("jitter: input peak to peak 1 px, output ${(settled.max() - settled.min()) / px} px")
        assertThat(settled.max() - settled.min()).isLessThan(0.5 * px)
    }

    @Test fun filterFollowsMoveWithin150ms() {
        val move = 0.06 // a real move of 38 px at 640 wide (below the jump distance, so it is eased, not reset)
        fun reach(filtered: Boolean): List<Double> { // displayed share of the move at 0 ... 300 ms after the first result with it
            now = 0
            val f = filter(); val d = Display()
            var t = -10 * interval
            now = t
            while (t < 0) { val raw = q(); d.onResult(t, if (filtered) f.filter(raw)!! else raw); t += interval; now = t }
            val shares = ArrayList<Double>()
            var next = 0L
            for (ms in 0..300L) {
                if (ms == next) { now = ms; val raw = q(move); d.onResult(ms, if (filtered) f.filter(raw)!! else raw); next += interval }
                shares += (d.at(ms)!!.topLeft.x - 0.125) / move
            }
            return shares
        }
        val glideOnly = reach(false)
        val both = reach(true)
        fun timeTo(s: List<Double>, share: Double) = s.indexOfFirst { it >= share }
        println("share of a 38 px move shown: at 150 ms glide only %.2f, filter + glide %.2f; time to 90%%: glide only %d ms, filter + glide %d ms"
            .format(glideOnly[150], both[150], timeTo(glideOnly, 0.9), timeTo(both, 0.9)))
        assertThat(both[150]).isGreaterThanOrEqualTo(0.9)
        // the filter must not add to the lag of the glide that is already there
        assertThat(timeTo(both, 0.9)).isLessThanOrEqualTo(timeTo(glideOnly, 0.9) + 30)
        // and it keeps moving the right way: never ahead of the move, never backwards
        assertThat(both.zipWithNext().all { (a, b) -> b >= a - 1e-9 }).isTrue()
        assertThat(both.max()).isLessThanOrEqualTo(1.0 + 1e-9)
    }

    @Test fun filterResetsOnJump() {
        val f = filter()
        f.filter(q()); now += interval
        f.filter(q()); now += interval
        // more than the agreement distance of the shown outline: drawn where it is, not eased towards it
        val far = q(0.2, 0.0)
        assertThat(f.filter(far)).isEqualTo(far)
    }

    @Test fun filterResetsWhenTheOutlineIsHidden() {
        val f = filter()
        f.filter(q()); now += interval
        assertThat(f.filter(null)).isNull()
        now += interval
        val back = q(0.05, 0.02) // small move, but nothing to ease from
        assertThat(f.filter(back)).isEqualTo(back)
    }

    @Test fun renamedCornersDoNotTwistTheOutline() {
        // the page turns a little further and the corner names move on (createQuad names them by angle): no flip
        val f = filter()
        val a = q()
        f.filter(a); now += interval
        val renamed = Quad(a.topRight, a.bottomRight, a.bottomLeft, a.topLeft)
        val out = f.filter(renamed)!!
        assertThat(out.topLeft.x).isBetween(a.topLeft.x - 1e-9, a.topLeft.x + 1e-9)
    }

    @Test fun nonFiniteInputResetsAndPassesThrough() {
        val f = filter()
        f.filter(q()); now += interval
        val bad = q(Double.NaN, 0.0)
        assertThat(f.filter(bad)).isEqualTo(bad) // passed on as it is, nothing remembered from it
        now += interval
        val next = q(0.01, 0.0)
        assertThat(f.filter(next)).isEqualTo(next) // starts again from the next good quad
    }
}
