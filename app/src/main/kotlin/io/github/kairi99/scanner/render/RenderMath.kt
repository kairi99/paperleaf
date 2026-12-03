// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.render

import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import java.security.MessageDigest
import java.util.Locale

/**
 * A short, stable hash (12 hex characters of SHA-256) of everything that changes how a page looks: the corners
 * (rounded to 6 decimals), rotation, photo names, back side and idCard. The filter is not in it: it is in the cache file name,
 * so every filter's preview of the same geometry is kept. Same on every run and device.
 */
fun editKey(page: StoredPage): String {
    fun corners(c: List<Double>?) = c?.joinToString(",") { String.format(Locale.ROOT, "%.6f", it) } ?: "none"
    val back = page.back?.let { "${it.photo}|${corners(it.corners)}|${it.rotation}" } ?: "none"
    val canonical = "v1|${corners(page.corners)}|${page.rotation}|${page.photo}|$back|${page.idCard}"
    return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }.take(12)
}

/**
 * [editKey] plus the placed signatures (id and box, 6 decimals): the key of cached previews, which must change when a signature
 * is placed, moved or removed. Without signatures it is the editKey itself. [editKey] stays geometry-only: OCR caches and Word area
 * choices use it and must not reset when a signature is added. "sig2" is the signature drawing version: bump it when drawing changes, so stale cached previews are not reused.
 */
fun previewKey(page: StoredPage): String {
    if (page.signatures.isEmpty()) return editKey(page)
    val sigs = page.signatures.joinToString(";") { s -> s.sigId + ":" + s.box.joinToString(",") { String.format(Locale.ROOT, "%.6f", it) } }
    return MessageDigest.getInstance("SHA-256").digest("sig2|${editKey(page)}|$sigs".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }.take(12)
}

/**
 * The `inSampleSize` (a power of 2) that leaves the decoded long side as small as possible but still at least
 * [maxLongSide] (so at most 2 x [maxLongSide] when the photo is large enough). 1 when the photo is already smaller.
 */
fun decodeSampleSize(width: Int, height: Int, maxLongSide: Int): Int {
    val long = maxOf(width, height)
    var s = 1
    while (long / (s * 2) >= maxLongSide) s *= 2
    return s
}

/**
 * Runs at most [max] jobs at once; the others wait their turn. A caller cancelled while waiting (its screen closed) never
 * starts its job, even if the slot reached it at the very moment of the cancel. A job that has started runs to the end.
 */
class JobLimiter(max: Int) {
    private val slots = Semaphore(max)
    suspend fun <T> run(job: suspend () -> T): T {
        slots.acquire()
        try {
            currentCoroutineContext().ensureActive()
            return job()
        } finally {
            slots.release()
        }
    }
}
