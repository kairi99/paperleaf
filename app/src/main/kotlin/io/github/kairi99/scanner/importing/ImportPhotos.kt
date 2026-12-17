// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.importing

import kotlin.coroutines.cancellation.CancellationException

const val IMPORT_MAX_LONG_SIDE = 4000
const val IMPORT_MAX_PIXELS = 100_000_000L

/** The power-of-two `inSampleSize` that brings the long side to at most [maxLongSide] (1 when it already fits). */
fun importSampleSize(width: Int, height: Int, maxLongSide: Int = IMPORT_MAX_LONG_SIDE): Int {
    val long = maxOf(width, height)
    var s = 1
    while ((long + s - 1) / s > maxLongSide) s *= 2
    return s
}

/** What still has to be scaled after decoding (decoders may round) so the long side is at most [maxLongSide]; 1 when nothing. */
fun importRemainderScale(width: Int, height: Int, maxLongSide: Int = IMPORT_MAX_LONG_SIDE): Float =
    maxOf(width, height).let { if (it > maxLongSide) maxLongSide.toFloat() / it else 1f }

/** True for images over 100 megapixels, judged from the size alone, before anything is decoded. */
fun tooManyPixels(width: Int, height: Int) = width.toLong() * height > IMPORT_MAX_PIXELS

/** Why an image whose bounds were read can't be imported ("bad bounds" or "too large"), or null when it can. */
fun importBoundsProblem(width: Int, height: Int): String? = when {
    width <= 0 || height <= 0 -> "bad bounds"
    tooManyPixels(width, height) -> "too large"
    else -> null
}

/** Fills [canvas] white, then draws the photo, so a transparent PNG saves as white in the JPEG. */
fun <C> drawOnWhite(canvas: C, fillWhite: (C) -> Unit, drawPhoto: (C) -> Unit) {
    fillWhite(canvas)
    drawPhoto(canvas)
}

/** Where a saved photo went. */
/** [noEdges] is true when no page edges were found, so the whole photo was kept. */
data class SavedPage(val docId: String, val pageId: String, val noEdges: Boolean = false)

/** [docId] and [firstPageId] are null when nothing was imported. */
data class ImportResult(val docId: String?, val imported: Int, val skipped: Int, val firstPageId: String? = null, val noEdges: Boolean = false)

/**
 * Imports [items] in order, one at a time. [toJpeg] gives an upright JPEG (null, an exception or running out of memory
 * means skipped); [save] stores it (given the document id, null for the first one so the first success creates the
 * document; null back means skipped). [onProgress] gets (finished, total) before the first item and after each.
 */
suspend fun <T> importPhotos(
    items: List<T>, toJpeg: (T) -> ByteArray?, save: suspend (docId: String?, jpeg: ByteArray) -> SavedPage?,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): ImportResult {
    var doc: SavedPage? = null
    var first: String? = null
    var imported = 0
    var noEdges = false
    onProgress(0, items.size)
    items.forEachIndexed { i, item ->
        val saved = try {
            toJpeg(item)?.let { save(doc?.docId, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
        if (saved != null) { imported++; if (saved.noEdges) noEdges = true; if (doc == null) { doc = saved; first = saved.pageId } }
        onProgress(i + 1, items.size)
    }
    return ImportResult(doc?.docId, imported, items.size - imported, first, noEdges)
}
