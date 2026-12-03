// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ocr

import io.github.kairi99.scanner.IdleScheduler
import io.github.kairi99.scanner.IdleTimer
import io.github.kairi99.scanner.NoIdleScheduler
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * One recognised word. [box] is (x0, y0, x1, y1), each 0 to 1 of the rendered page (top-left origin). [conf] is Tesseract's
 * confidence, 0 to 100; caches made before it existed load as 100 (sure).
 */
@Serializable
data class OcrWord(val text: String, val box: List<Double>, val conf: Float = 100f)

/** The text of one page: [text] is Tesseract's plain text in reading order; [words] are for selecting and the PDF text layer. */
@Serializable
data class PageText(val words: List<OcrWord>, val text: String)

/** A greyscale image Tesseract reads. [region] is (x, y, width, height) of where it sits on the page, each 0 to 1. */
interface OcrImage : AutoCloseable {
    val region: List<Double>
}

/** Makes the images of a page: side 0 is the front, side 1 the back of an ID card. */
interface OcrImages {
    suspend fun load(docId: String, page: StoredPage, side: Int): OcrImage
}

/** Words with boxes as 0 to 1 of the image they were read from. */
class RawWord(val text: String, val box: List<Double>, val conf: Float = 100f)
class RawOcr(val text: String, val words: List<RawWord>)

/** One Tesseract engine for one language set. [stop] may be called from any thread while [recognise] runs. */
interface OcrEngine {
    fun recognise(image: OcrImage): RawOcr
    fun stop()
    fun close()
}

/** Bumped when the cached content changes shape (v2: word confidence), so older files are ignored and re-made; the clean-up still removes them. */
const val OCR_CACHE_VERSION = "v2"

/** `<pageId>-<editKey>-<languages>[-<paper>]-<version>.json` (paper, a4 or letter, only for ID cards: it moves their boxes): the geometry (photo, corners, rotation, card back) and the languages, never the filter. */
fun ocrCacheName(page: StoredPage, langs: String, paper: String = "a4") =
    "${page.id}-${editKey(page)}-$langs${if (page.idCard) "-$paper" else ""}-$OCR_CACHE_VERSION.json"

private val CACHE_NAME = Regex("(.+)-[0-9a-f]{12}-(?:eng|spa|eng\\+spa)(?:-(?:a4|letter))?(?:-v\\d+)?\\.json")
private val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")

/**
 * Reads the text of saved pages. One shared instance: a [Mutex] lets one Tesseract job run at a time, the whole job runs on
 * [dispatcher] (Default, never the main thread), and a caller that is cancelled stops waiting, stops the engine and writes
 * nothing. One engine is kept for the current language set and is rebuilt when the languages change (or after a stop).
 * Results are cached in `cacheDir/ocr/`; a damaged cache file is made again. Pages are only read, never changed.
 */
class OcrService(
    cacheDir: File,
    private val languages: () -> String,
    private val images: OcrImages,
    private val newEngine: (String) -> OcrEngine,
    private val dispatcher: CoroutineDispatcher,
    private val paper: () -> String = { "a4" },
    idle: IdleScheduler = NoIdleScheduler,
) {
    private val idleTimer = IdleTimer(idle) { releaseIfIdle() }
    private val dir = File(cacheDir, "ocr")
    private val mutex = Mutex()
    private var engine: OcrEngine? = null // guarded by mutex
    private var engineLangs = ""
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun recognise(docId: String, page: StoredPage): PageText {
        require(page.id.matches(SAFE_ID)) { "page id is not a plain id" }
        val langs = OcrLanguages.normalise(languages())
        val file = File(dir, ocrCacheName(page, langs, paper()))
        return withContext(dispatcher) {
          try {
            readCache(file) ?: mutex.withLock {
                readCache(file) ?: run {
                    val e = engineFor(langs)
                    try {
                        // A cancelled caller tells Tesseract to stop at once instead of finishing the page.
                        coroutineScope {
                            val done = java.util.concurrent.atomic.AtomicBoolean()
                            val watcher = launch(Dispatchers.Unconfined) {
                                try { awaitCancellation() } catch (c: CancellationException) { if (!done.get()) e.stop(); throw c }
                            }
                            try {
                                read(docId, page, e).also { ensureActive(); writeCache(file, page.id, it) }
                            } finally {
                                done.set(true); watcher.cancel()
                            }
                        }
                    } catch (ex: CancellationException) {
                        dropEngine() // a stopped engine is not reused
                        throw ex
                    }
                }
            }
          } finally {
            idleTimer.touch() // the engine is freed after 30 s without a job
          }
        }
    }

    /** Frees the Tesseract engine unless a job is running (it is made again on the next use). True when nothing was running. */
    fun releaseIfIdle(): Boolean {
        if (!mutex.tryLock()) return false
        try { dropEngine() } finally { mutex.unlock() }
        return true
    }

    private suspend fun read(docId: String, page: StoredPage, e: OcrEngine): PageText {
        val words = mutableListOf<OcrWord>()
        val texts = mutableListOf<String>()
        for (side in 0 until if (page.idCard && page.back != null) 2 else 1) {
            currentCoroutineContext().ensureActive() // cancelled between sides: the next side is never made
            images.load(docId, page, side).use { img ->
                val raw = e.recognise(img)
                val (rx, ry, rw, rh) = img.region
                raw.words.mapTo(words) { w ->
                    OcrWord(w.text, listOf(rx + w.box[0] * rw, ry + w.box[1] * rh, rx + w.box[2] * rw, ry + w.box[3] * rh), w.conf)
                }
                texts += raw.text.trim()
            }
        }
        return PageText(words, texts.joinToString("\n"))
    }

    private fun engineFor(langs: String): OcrEngine {
        engine?.let { if (engineLangs == langs) return it }
        dropEngine()
        return newEngine(langs).also { engine = it; engineLangs = langs }
    }

    private fun dropEngine() { engine?.close(); engine = null }

    // A missing or damaged file is simply made again.
    private fun readCache(file: File): PageText? {
        if (!file.isFile) return null
        return try {
            json.decodeFromString(PageText.serializer(), file.readText())
        } catch (_: Exception) {
            file.delete(); null
        }
    }

    // A failed write only costs speed next time. Old files of this page (any other key or languages) are removed.
    private fun writeCache(file: File, pageId: String, text: PageText) {
        var tmp: File? = null
        try {
            dir.mkdirs()
            tmp = File.createTempFile("tmp-", ".tmp", dir)
            tmp.writeText(json.encodeToString(PageText.serializer(), text))
            if (!tmp.renameTo(file)) throw IOException("rename failed")
            dir.listFiles()?.forEach {
                val m = CACHE_NAME.matchEntire(it.name)
                if (m != null && m.groupValues[1] == pageId && it.name != file.name) it.delete()
            }
        } catch (_: IOException) {
        } finally {
            tmp?.delete()
        }
    }
}

/**
 * Makes sure [dir] holds each file of [sizes] (name to byte size) copied from [open]. A file of the right size is kept, so
 * a second start copies nothing; a missing or wrong-sized (damaged) one is copied again via a temp file and rename.
 * Sizes, not dates, decide: an app update that ships a different file changes the size table.
 */
fun installTessdata(open: (String) -> InputStream, dir: File, sizes: Map<String, Long>) {
    dir.mkdirs()
    for ((name, size) in sizes) {
        val target = File(dir, name)
        if (target.isFile && target.length() == size) continue
        val tmp = File(dir, "$name.tmp")
        try {
            open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.length() == size) { "$name has the wrong size" }
            if (!tmp.renameTo(target)) throw IOException("rename failed")
        } finally {
            tmp.delete()
        }
    }
}
