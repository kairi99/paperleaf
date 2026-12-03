// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.StorageException
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

sealed interface CaptureResult {
    /**
     * The photo is saved as [page] in [document]. [corners] is what was stored (8 values from 0 to 1: top-left,
     * top-right, bottom-right, bottom-left, relative to the photo as photo viewers show it), or null for the
     * whole image. [detectionFailed] is true only when detection threw; a photo with no page found is not a failure.
     */
    data class Saved(
        val document: StoredDocument, val page: StoredPage, val corners: List<Double>?, val detectionFailed: Boolean,
    ) : CaptureResult

    /** Nothing was added. Earlier pages are untouched. (A new, still empty document can remain if this follows `create`.) */
    data class Failed(val error: StorageException) : CaptureResult
}

/**
 * Saves a captured photo and finds the page corners in it. Plain Kotlin: the store and the detection are passed in.
 *
 * **Rotation.** [capture] gets [exifRotation] (0, 90, 180 or 270 degrees clockwise), the turn that photo viewers
 * apply to show the saved JPEG upright. The Android code reads it from the JPEG's own EXIF orientation
 * (see [JpegPageDetector.readExifOrientation]). The saved bytes are never rotated or re-encoded. [detect] must
 * return corners relative (0 to 1) to the photo **after** that rotation, so they match how viewers display the file.
 * The rotation is applied once, inside [detect]; it is not stored in the page ([StoredPage.rotation] stays 0, which
 * is the user's own page rotation from the Edit screen, not the EXIF one).
 *
 * **Threads.** [capture] does all file and detection work on [dispatcher]. It runs in `NonCancellable`: if the
 * caller is cancelled at any point, detection and saving still finish and the page **stays saved**; the caller
 * is still cancelled (it may get the cancellation when [capture] returns or at its next suspension point).
 *
 * **Failures.** A [StorageException] becomes [CaptureResult.Failed]. If [detect] throws an [Exception], the page is
 * still saved with null corners and `detectionFailed = true`. Anything else (invalid arguments, other
 * `IllegalStateException`s from the store, errors such as out of memory) is a bug or a fatal condition and is
 * thrown to the caller.
 *
 * @param defaultName makes the name of a new document from the time; the app builds it from the app's language.
 */
class CapturePipeline(
    private val store: DocumentStore,
    private val dispatcher: CoroutineDispatcher,
    private val defaultName: (Long) -> String,
    private val detect: (jpegBytes: ByteArray, exifRotation: Int) -> Quad?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Saves [jpegBytes] to [docId], or to a new document when it is null. [idCard] makes it the front of an ID card page. */
    suspend fun capture(docId: String?, jpegBytes: ByteArray, exifRotation: Int, idCard: Boolean = false): CaptureResult =
        save(jpegBytes, exifRotation) { corners ->
            val id = docId ?: store.create(defaultName(clock())).id
            val doc = store.addPage(id, { it.writeBytes(jpegBytes) }, corners, idCard)
            doc to doc.pages.last()
        }

    /** Saves [jpegBytes] as the back of the ID card page [pageId] (same rules as [capture]). A failure leaves the card one-sided. */
    suspend fun captureBack(docId: String, pageId: String, jpegBytes: ByteArray, exifRotation: Int): CaptureResult =
        save(jpegBytes, exifRotation) { corners ->
            val doc = store.addCardBack(docId, pageId, { it.writeBytes(jpegBytes) }, corners)
            doc to doc.pages.first { it.id == pageId }
        }

    /**
     * Replaces the photo of [side] of [pageId] with [jpegBytes] (same rules as [capture]). The old photo is deleted by
     * the store only after the new one and the JSON are saved, so a failure leaves the page as it was.
     */
    suspend fun retake(docId: String, pageId: String, side: CardSide, jpegBytes: ByteArray, exifRotation: Int): CaptureResult =
        save(jpegBytes, exifRotation) { corners ->
            val doc = store.replacePhoto(docId, pageId, side, { it.writeBytes(jpegBytes) }, corners)
            doc to doc.pages.first { it.id == pageId }
        }

    private suspend fun save(
        jpegBytes: ByteArray, exifRotation: Int, write: (corners: List<Double>?) -> Pair<StoredDocument, StoredPage>,
    ): CaptureResult {
        require(exifRotation in VALID_ROTATIONS) { "exifRotation must be 0, 90, 180 or 270: $exifRotation" }
        // NonCancellable: once a photo is captured, detection and saving always finish (a lost scan is worse than
        // a wasted second). The caller stays cancelled.
        return withContext(dispatcher + NonCancellable) {
            var detectionFailed = false
            val quad = try {
                detect(jpegBytes, exifRotation)
            } catch (e: Exception) {
                detectionFailed = true
                null
            }
            val corners = quad?.let(::cornerValues)
            try {
                val (doc, page) = write(corners)
                CaptureResult.Saved(doc, page, corners, detectionFailed)
            } catch (e: StorageException) {
                CaptureResult.Failed(e)
            }
        }
    }

    private companion object {
        val VALID_ROTATIONS = setOf(0, 90, 180, 270)
    }
}

/** The 8 corner values in storage order, or null when any is not finite or outside 0 to 1. Values are never clamped. */
internal fun cornerValues(q: Quad): List<Double>? =
    listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft).flatMap { listOf(it.x, it.y) }
        .takeIf { v -> v.all { it.isFinite() && it in 0.0..1.0 } }

/** Rotation in degrees clockwise (0, 90, 180, 270) and whether the photo is also mirrored. */
data class ExifOrientation(val rotation: Int, val mirrored: Boolean)

/**
 * Maps an EXIF orientation tag to a rotation. 1, 6, 3 and 8 are 0, 90, 180 and 270. The mirrored tags (2, 4, 5, 7)
 * keep only their rotation (0, 180, 270, 90) and set `mirrored`. Missing (0) or unknown tags give 0.
 */
fun exifOrientation(tag: Int): ExifOrientation = when (tag) {
    1 -> ExifOrientation(0, false)
    6 -> ExifOrientation(90, false)
    3 -> ExifOrientation(180, false)
    8 -> ExifOrientation(270, false)
    2 -> ExifOrientation(0, true)
    4 -> ExifOrientation(180, true)
    5 -> ExifOrientation(270, true)
    7 -> ExifOrientation(90, true)
    else -> ExifOrientation(0, false)
}

/**
 * The power-of-two `inSampleSize` that makes a decoded copy of a [width] x [height] photo at most [maxPixels] pixels
 * (BitmapFactory rounds each side up, so that is what is counted). 1 when it already fits.
 */
fun chooseInSampleSize(width: Int, height: Int, maxPixels: Int): Int {
    require(width > 0 && height > 0 && maxPixels > 0) { "sizes must be positive: $width x $height, $maxPixels" }
    var s = 1
    while (((width + s - 1) / s).toLong() * ((height + s - 1) / s) > maxPixels) s *= 2
    return s
}
