// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ocr

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.settings.ThemeStore
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.StoredSide
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class OcrServiceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val corners = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
    private fun page(id: String = "p1") = StoredPage(id, "a.jpg", corners)

    private class FakeImage(val label: String, override val region: List<Double> = listOf(0.0, 0.0, 1.0, 1.0)) : OcrImage {
        var closed = false
        override fun close() { closed = true }
    }

    private class FakeImages(val onLoad: suspend (StoredPage, Int) -> Unit = { _, _ -> }) : OcrImages {
        val loads = mutableListOf<String>()
        override suspend fun load(docId: String, page: StoredPage, side: Int): OcrImage {
            onLoad(page, side)
            loads += "${page.id}/$side"
            return FakeImage("${page.id}/$side", if (side == 0 && !page.idCard) listOf(0.0, 0.0, 1.0, 1.0) else listOf(0.0, side * 0.5, 1.0, 0.5))
        }
    }

    private class FakeEngine(val onRecognise: (OcrImage) -> Unit = {}) : OcrEngine {
        val seen = mutableListOf<String>()
        var stopped = false; var closed = false
        override fun recognise(image: OcrImage): RawOcr {
            onRecognise(image)
            seen += (image as FakeImage).label
            return RawOcr("text ${image.label}", listOf(RawWord("w${image.label}", listOf(0.5, 0.5, 1.0, 1.0))))
        }
        override fun stop() { stopped = true }
        override fun close() { closed = true }
    }

    private fun service(images: OcrImages, engine: () -> OcrEngine, langs: () -> String = { "eng+spa" }, created: AtomicInteger = AtomicInteger()) =
        OcrService(tmp.root, langs, images, { created.incrementAndGet(); engine() }, Dispatchers.Default)

    @Test fun ocrCacheKeyHasVersion() {
        assertThat(ocrCacheName(page(), "eng")).endsWith("-v2.json")
        assertThat(ocrCacheName(page(), "eng")).isNotEqualTo("${page().id}-${editKey(page())}-eng.json") // the pre-version name is never read
    }

    @Test fun ocrCacheKeyChangesWithGeometryAndLanguages() {
        val base = page()
        val names = listOf(
            ocrCacheName(base, "eng+spa"),
            ocrCacheName(base, "eng"),
            ocrCacheName(base, "spa"),
            ocrCacheName(base.copy(rotation = 90), "eng+spa"),
            ocrCacheName(base.copy(corners = null), "eng+spa"),
            ocrCacheName(base.copy(photo = "b.jpg"), "eng+spa"),
            ocrCacheName(base.copy(idCard = true, back = StoredSide("c.jpg", corners, 0)), "eng+spa"),
        )
        assertThat(names).doesNotHaveDuplicates()
        assertThat(ocrCacheName(base, "eng+spa")).isEqualTo("p1-${editKey(base)}-eng+spa-v2.json")
        for (f in PageFilter.entries) assertThat(ocrCacheName(base.copy(filter = f), "eng+spa")).isEqualTo(names[0]) // the filter is ignored
    }

    @Test fun cardOcrKeyChangesWithPaperSize() {
        val card = page().copy(idCard = true, back = StoredSide("c.jpg", corners, 0))
        assertThat(ocrCacheName(card, "eng", "a4")).isNotEqualTo(ocrCacheName(card, "eng", "letter"))
        assertThat(ocrCacheName(card, "eng", "letter")).endsWith("-eng-letter-v2.json")
        // A flat page has no paper in its key.
        assertThat(ocrCacheName(page(), "eng", "a4")).isEqualTo(ocrCacheName(page(), "eng", "letter"))
    }

    @Test fun atLeastOneLanguageStaysOn() {
        assertThat(OcrLanguages.normalise(null)).isEqualTo("eng+spa")
        for (bad in listOf("", "fra", "ENG", "spa+eng", " eng")) assertThat(OcrLanguages.normalise(bad)).describedAs(bad).isEqualTo("eng+spa")
        for (ok in listOf("eng", "spa", "eng+spa")) assertThat(OcrLanguages.normalise(ok)).isEqualTo(ok)
        assertThat(OcrLanguages.toggle("eng+spa", "spa")).isEqualTo("eng")
        assertThat(OcrLanguages.toggle("eng+spa", "eng")).isEqualTo("spa")
        assertThat(OcrLanguages.toggle("eng", "spa")).isEqualTo("eng+spa")
        assertThat(OcrLanguages.toggle("eng", "eng")).isEqualTo("eng") // the last one cannot be unchecked
        assertThat(OcrLanguages.toggle("spa", "spa")).isEqualTo("spa")
        assertThat(OcrLanguages.canUncheck("eng+spa")).isTrue()
        assertThat(OcrLanguages.canUncheck("eng")).isFalse()
        // The setting remembers its choice and repairs an unknown stored value.
        val map = mutableMapOf<String, String>()
        val store = object : ThemeStore {
            override fun getString(key: String) = map[key]
            override fun putString(key: String, value: String) { map[key] = value }
        }
        val s = OcrLanguageSetting(store)
        assertThat(s.value).isEqualTo("eng+spa")
        s.toggle("spa"); assertThat(map["ocr_langs"]).isEqualTo("eng"); s.toggle("eng"); assertThat(map["ocr_langs"]).isEqualTo("eng")
        map["ocr_langs"] = "klingon"; assertThat(OcrLanguageSetting(store).value).isEqualTo("eng+spa")
    }

    @Test fun oldUnversionedCacheIsIgnoredAndRemoved() = runBlocking<Unit> {
        val engine = FakeEngine(); val s = service(FakeImages(), { engine })
        val old = java.io.File(tmp.root, "ocr/p1-${editKey(page())}-eng+spa.json").also { it.parentFile!!.mkdirs(); it.writeText("""{"words":[],"text":"stale"}""") }
        assertThat(s.recognise("d", page()).text).isEqualTo("text p1/0") // not "stale"
        assertThat(old.exists()).isFalse()
    }

    @Test fun cachedResultIsReusedAndRebuiltWhenCorrupt() = runBlocking<Unit> {
        val engine = FakeEngine(); val images = FakeImages(); val created = AtomicInteger()
        val s = service(images, { engine }, created = created)
        val first = s.recognise("d", page())
        assertThat(first.text).isEqualTo("text p1/0")
        assertThat(s.recognise("d", page())).isEqualTo(first)
        assertThat(engine.seen).hasSize(1) // second call came from the file
        val file = java.io.File(tmp.root, "ocr/${ocrCacheName(page(), "eng+spa")}")
        file.writeText("{ not json")
        assertThat(s.recognise("d", page())).isEqualTo(first)
        assertThat(engine.seen).hasSize(2)
        // Changing the geometry writes a new file and removes the page's old one.
        s.recognise("d", page().copy(rotation = 90))
        assertThat(java.io.File(tmp.root, "ocr").list()!!.toList()).containsExactly(ocrCacheName(page().copy(rotation = 90), "eng+spa"))
    }

    @Test fun wordBoxesAreMappedToThePage() = runBlocking<Unit> {
        val card = page().copy(idCard = true, back = StoredSide("b.jpg", corners, 0))
        val r = service(FakeImages(), { FakeEngine() }).recognise("d", card)
        assertThat(r.text).isEqualTo("text p1/0\ntext p1/1")
        // The fake's word box is (0.5, 0.5, 1, 1) of its image; side 1 sits in the lower half of the page.
        assertThat(r.words.map { it.box }).containsExactly(listOf(0.5, 0.25, 1.0, 0.5), listOf(0.5, 0.75, 1.0, 1.0))
    }

    @Test fun oneOcrJobAtATime() = runBlocking<Unit> {
        val running = AtomicInteger(); val peak = AtomicInteger()
        val started = Channel<Unit>(Channel.UNLIMITED)
        val latch = CountDownLatch(1)
        val engine = FakeEngine {
            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            started.trySend(Unit)
            latch.await()
            running.decrementAndGet()
        }
        val created = AtomicInteger()
        val s = service(FakeImages(), { engine }, created = created)
        val jobs = List(3) { i -> launch(Dispatchers.Default) { s.recognise("d", page("p$i")) } }
        started.receive()
        repeat(50) { yield() } // gives the other two time to run into the lock; they cannot start while the first is held
        latch.countDown()
        jobs.joinAll()
        assertThat(engine.seen).hasSize(3)
        assertThat(peak.get()).isEqualTo(1)
        assertThat(created.get()).isEqualTo(1) // one engine for the language set, reused
    }

    @Test fun engineIsRecreatedWhenLanguagesChange() = runBlocking<Unit> {
        var langs = "eng+spa"
        val engines = mutableListOf<FakeEngine>()
        val s = service(FakeImages(), { FakeEngine().also { engines += it } }, { langs })
        s.recognise("d", page("a"))
        langs = "eng"
        s.recognise("d", page("a"))
        assertThat(engines).hasSize(2)
        assertThat(engines[0].closed).isTrue()
    }

    @Test fun ocrCancelStopsBetweenPages() = runBlocking<Unit> {
        val entered = CompletableDeferred<Unit>()
        val gate = CountDownLatch(1)
        val engine = FakeEngine { entered.complete(Unit); gate.await() }
        val images = FakeImages()
        val s = service(images, { engine })
        val card = page("c1").copy(idCard = true, back = StoredSide("b.jpg", corners, 0))
        val job = launch { for (p in listOf(card, page("p2"), page("p3"))) s.recognise("d", p) }
        entered.await() // inside the first side of the first page
        val cancelling = launch { job.cancelAndJoin() }
        while (!engine.stopped) yield() // the engine is told to stop as soon as the job is cancelled
        gate.countDown()
        cancelling.join()
        assertThat(engine.seen).containsExactly("c1/0") // not the card's back, and not the next pages
        assertThat(images.loads).containsExactly("c1/0")
        assertThat(engine.closed).isTrue() // a stopped engine is not reused
        assertThat(java.io.File(tmp.root, "ocr").list().orEmpty().toList()).isEmpty() // nothing half-done is cached
    }

    @Test fun tessdataIsCopiedAndDamagedCopyReplaced() {
        val sizes = mapOf("eng.traineddata" to 5L, "spa.traineddata" to 3L)
        val src = mapOf("eng.traineddata" to "hello", "spa.traineddata" to "abc")
        val opened = mutableListOf<String>()
        val open = { n: String -> opened += n; ByteArrayInputStream(src.getValue(n).toByteArray()) }
        val dir = java.io.File(tmp.root, "tessdata")
        installTessdata(open, dir, sizes)
        assertThat(dir.resolve("eng.traineddata").readText()).isEqualTo("hello")
        opened.clear()
        installTessdata(open, dir, sizes)
        assertThat(opened).isEmpty() // right size: not copied again
        dir.resolve("spa.traineddata").writeText("ab") // damaged
        dir.resolve("eng.traineddata").writeText("HELLO") // same size, kept: sizes are the check
        installTessdata(open, dir, sizes)
        assertThat(opened).containsExactly("spa.traineddata")
        assertThat(dir.resolve("spa.traineddata").readText()).isEqualTo("abc")
        assertThat(dir.list()!!.toList()).containsExactlyInAnyOrder("eng.traineddata", "spa.traineddata") // no temp files left
    }
}
