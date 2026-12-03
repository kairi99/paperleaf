// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import io.github.kairi99.scanner.ocr.OcrEngine
import io.github.kairi99.scanner.ocr.OcrImage
import io.github.kairi99.scanner.ocr.OcrImages
import io.github.kairi99.scanner.ocr.OcrService
import io.github.kairi99.scanner.ocr.RawOcr
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.word.Detected
import io.github.kairi99.scanner.word.LayoutDetector
import io.github.kairi99.scanner.word.LayoutModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch

class IdleReleaseTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A fake clock: tasks wait until [fire] runs the newest one that was not cancelled. */
    private class FakeScheduler : IdleScheduler {
        private class Entry(val task: Runnable) { var cancelled = false }
        private val entries = mutableListOf<Entry>()
        val delays = mutableListOf<Long>()
        override fun schedule(delayMs: Long, task: Runnable): AutoCloseable {
            delays += delayMs
            val e = Entry(task).also { entries += it }
            return AutoCloseable { e.cancelled = true }
        }
        fun fire() { entries.filter { !it.cancelled }.forEach { it.cancelled = true; it.task.run() } }
        /** Runs every task, even a cancelled one, like a timer that was already running. */
        fun fireStale(i: Int) = entries[i].task.run()
    }

    private class FakeModel : LayoutModel {
        var closed = false
        override fun run(page: Bitmap): List<Detected> = emptyList()
        override fun close() { closed = true }
    }

    private class Layout(val sched: FakeScheduler = FakeScheduler()) {
        val models = mutableListOf<FakeModel>()
        val detector = LayoutDetector({ FakeModel().also { models += it } }, sched, Dispatchers.Unconfined)
        suspend fun use() = detector.withModel { 1 }
    }

    private val corners = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
    private fun page(id: String) = StoredPage(id, "a.jpg", corners)

    private class Image : OcrImage { override val region = listOf(0.0, 0.0, 1.0, 1.0); override fun close() {} }
    private class Engine(val onRecognise: () -> Unit = {}) : OcrEngine {
        var closed = false
        override fun recognise(image: OcrImage): RawOcr { onRecognise(); return RawOcr("t", emptyList()) }
        override fun stop() {}
        override fun close() { closed = true }
    }

    private class Ocr(dir: java.io.File, val sched: FakeScheduler = FakeScheduler(), onRecognise: () -> Unit = {}) {
        val engines = mutableListOf<Engine>()
        val service = OcrService(
            dir, { "eng" }, object : OcrImages { override suspend fun load(docId: String, page: StoredPage, side: Int): OcrImage = Image() },
            { Engine(onRecognise).also { engines += it } }, Dispatchers.Unconfined, idle = sched,
        )
    }

    @Test fun layoutReleasedAfterIdle() = runBlocking<Unit> {
        val l = Layout()
        l.use()
        assertThat(l.sched.delays).containsExactly(IDLE_RELEASE_MS)
        assertThat(l.detector.isLoaded).isTrue()
        l.sched.fire()
        assertThat(l.detector.isLoaded).isFalse()
        assertThat(l.models.single().closed).isTrue()
    }

    @Test fun ocrReleasedAfterIdle() = runBlocking<Unit> {
        val o = Ocr(tmp.root)
        o.service.recognise("d", page("a"))
        assertThat(o.engines.single().closed).isFalse()
        o.sched.fire()
        assertThat(o.engines.single().closed).isTrue()
    }

    @Test fun notReleasedWhileRunning() = runBlocking<Unit> {
        val l = Layout()
        l.use() // timer 0 is waiting
        val inside = CountDownLatch(1); val gate = CountDownLatch(1)
        val job = launch(Dispatchers.Default) { l.detector.withModel { inside.countDown(); gate.await() } }
        inside.await()
        l.sched.fireStale(0) // the old countdown ends in the middle of a job
        assertThat(l.detector.releaseIfIdle()).isFalse()
        assertThat(l.models.single().closed).isFalse()
        gate.countDown(); job.join()
        l.sched.fire() // the job's own countdown, once it is over
        assertThat(l.models.single().closed).isTrue()

        val inOcr = CountDownLatch(1); val ocrGate = CountDownLatch(1)
        val o = Ocr(tmp.root, onRecognise = { inOcr.countDown(); ocrGate.await() })
        val ocrJob = launch(Dispatchers.Default) { o.service.recognise("d", page("b")) }
        inOcr.await()
        assertThat(o.service.releaseIfIdle()).isFalse()
        assertThat(o.engines.single().closed).isFalse()
        ocrGate.countDown(); ocrJob.join()
        assertThat(o.service.releaseIfIdle()).isTrue()
        assertThat(o.engines.single().closed).isTrue()
    }

    @Test fun recreatedOnNextUse() = runBlocking<Unit> {
        val l = Layout()
        l.use(); l.sched.fire(); l.use()
        assertThat(l.models).hasSize(2)
        assertThat(l.models[1].closed).isFalse()
        val o = Ocr(tmp.root)
        o.service.recognise("d", page("a")); o.sched.fire(); o.service.recognise("d", page("b"))
        assertThat(o.engines).hasSize(2)
        assertThat(o.engines[1].closed).isFalse()
    }

    @Test fun trimMemoryReleasesWhenIdle() = runBlocking<Unit> {
        val l = Layout(); val o = Ocr(tmp.root)
        l.use(); o.service.recognise("d", page("a"))
        releaseOnTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, { l.detector.releaseIfIdle() }, { o.service.releaseIfIdle() })
        assertThat(l.models.single().closed).isFalse() // not low enough yet
        assertThat(o.engines.single().closed).isFalse()
        releaseOnTrim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, { l.detector.releaseIfIdle() }, { o.service.releaseIfIdle() })
        assertThat(l.models.single().closed).isTrue()
        assertThat(o.engines.single().closed).isTrue()
        assertThat(shouldReleaseOnTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)).isTrue()
        // while a job runs, a trim leaves it alone
        val inside = CountDownLatch(1); val gate = CountDownLatch(1)
        val job = launch(Dispatchers.Default) { l.detector.withModel { inside.countDown(); gate.await() } }
        inside.await()
        releaseOnTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, { l.detector.releaseIfIdle() })
        assertThat(l.models.last().closed).isFalse()
        gate.countDown(); job.join()
    }
}
