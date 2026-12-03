// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.render

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.StoredSide
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RenderMathTest {
    private val corners = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
    private val base = StoredPage("p1", "a.jpg", corners)

    @Test fun editKeyChangesWithEachEdit() {
        val back = StoredSide("b.jpg", corners, 0)
        val keys = listOf(
            base,
            base.copy(corners = corners.toMutableList().also { it[0] = 0.2 }),
            base.copy(corners = null),
            base.copy(rotation = 90),
            base.copy(photo = "c.jpg"),
            base.copy(idCard = true),
            base.copy(idCard = true, back = back),
            base.copy(idCard = true, back = back.copy(photo = "d.jpg")),
            base.copy(idCard = true, back = back.copy(rotation = 180)),
            base.copy(idCard = true, back = back.copy(corners = null)),
        ).map(::editKey)
        assertThat(keys).doesNotHaveDuplicates()
        assertThat(keys).allMatch { it.matches(Regex("[0-9a-f]{12}")) }
        assertThat(editKey(base)).isEqualTo(editKey(base.copy())) // stable
        assertThat(editKey(base.copy(corners = corners.map { it + 1e-9 }))).isEqualTo(editKey(base)) // 6 decimals
        assertThat(editKey(base.copy(id = "other"))).isEqualTo(editKey(base)) // the id is in the file name, not the key
    }

    @Test fun filterChangeKeepsEditKey() {
        for (f in PageFilter.values()) assertThat(editKey(base.copy(filter = f))).isEqualTo(editKey(base))
    }

    @Test fun sampleSizeKeepsLongSideAtMost2xTarget() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 12000 to 9000, 1000 to 700, 513 to 300, 256 to 256, 100 to 80)) {
            for (target in listOf(256, 512, 1024, 2048)) {
                val s = decodeSampleSize(w, h, target)
                assertThat(s and (s - 1)).isEqualTo(0) // power of 2
                val decoded = maxOf(w, h) / s
                if (maxOf(w, h) >= target) assertThat(decoded).isBetween(target, 2 * target) else assertThat(s).isEqualTo(1)
            }
        }
    }

    @Test fun jobLimitNeverExceeds2() { runBlocking {
        val limiter = JobLimiter(2)
        val gate = CompletableDeferred<Unit>()
        val started = Channel<Unit>(Channel.UNLIMITED)
        val running = AtomicInteger(); val peak = AtomicInteger(); val done = AtomicInteger()
        val jobs = List(6) {
            launch {
                limiter.run {
                    peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                    started.send(Unit)
                    gate.await()
                    running.decrementAndGet()
                    done.incrementAndGet()
                }
            }
        }
        repeat(2) { started.receive() }
        repeat(10) { yield() } // single thread: any job the limiter wrongly let in would have started by now
        assertThat(running.get()).isEqualTo(2)
        gate.complete(Unit)
        jobs.joinAll()
        assertThat(done.get()).isEqualTo(6)
        assertThat(peak.get()).isEqualTo(2)
    }
    }
    @Test fun closedScreenRendersAreSkipped() { runBlocking {
        val limiter = JobLimiter(1)
        val gate = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val ran = AtomicInteger()
        val holder = launch { limiter.run { firstStarted.complete(Unit); gate.await() } }
        firstStarted.await()
        val closed = List(3) { launch { limiter.run { ran.incrementAndGet() } } } // three screens waiting for the slot
        repeat(10) { yield() }
        closed.forEach { it.cancel() } // their screens close while they wait
        val open = launch { limiter.run { ran.incrementAndGet() } } // one screen stays open
        repeat(10) { yield() }
        gate.complete(Unit)
        (closed + open + holder).joinAll()
        assertThat(ran.get()).isEqualTo(1) // only the open screen's render started
        assertThat(limiter.run { 7 }).isEqualTo(7) // and the slot was given back
    }
    }
}
