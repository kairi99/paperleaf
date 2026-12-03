// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.capture.exifOrientation
import io.github.kairi99.scanner.render.decodeSampleSize
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.StorageException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val DISPLAY_PX = 2048

/** The upright photo for display (long side at most [DISPLAY_PX]), or null if it can't be read. Blocking: call on IO. */
private fun decodeUprightBitmap(file: File): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val exif = exifOrientation(ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED))
    val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
        inSampleSize = decodeSampleSize(bounds.outWidth, bounds.outHeight, DISPLAY_PX)
    }) ?: return null
    if (exif.rotation == 0 && !exif.mirrored) return decoded
    // The mirror comes first, then the turn, as PageRenderer does.
    val m = Matrix().apply { if (exif.mirrored) postScale(-1f, 1f); postRotate(exif.rotation.toFloat()) }
    return try { Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true) } finally { decoded.recycle() }
}

/**
 * Adjust corners for one side of one page. The photo is read on IO and never changed. Edits live here (so a turn of
 * the phone keeps them) and are saved only by [apply], through the store's updatePage, in [NonCancellable].
 */
class CornersViewModel(private val app: PaperleafApp, private val docId: String, private val pageId: String, private val side: CardSide) : ViewModel() {
    enum class Status { Loading, Ready, Unavailable }

    var status by mutableStateOf(Status.Loading); private set
    var bitmap by mutableStateOf<Bitmap?>(null); private set
    var corners by mutableStateOf(WHOLE_PHOTO); private set
    var saving by mutableStateOf(false); private set
    var saveError by mutableStateOf<EditMessage?>(null); private set
    private var start = WHOLE_PHOTO
    private var reset = WHOLE_PHOTO

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val page = app.store.get(docId).pages.first { it.id == pageId }
                    val photo = if (side == CardSide.BACK) page.back!!.photo else page.photo
                    val saved = if (side == CardSide.BACK) page.back!!.corners else page.corners
                    val detected = if (side == CardSide.BACK) page.back!!.detectedCorners else page.detectedCorners
                    decodeUprightBitmap(app.store.photoFile(docId, photo))?.let { Triple(it, saved, detected) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                }
            }
            if (loaded == null) { status = Status.Unavailable; return@launch }
            bitmap = loaded.first
            start = startCorners(loaded.second); corners = start
            reset = resetCorners(loaded.third, loaded.second)
            status = Status.Ready
        }
    }

    /** Shows [new] if it is a valid shape. Returns false (and changes nothing) when it is not. */
    fun move(new: List<Double>): Boolean {
        if (!cornersValid(new)) return false
        corners = new
        return true
    }

    fun resetToDetected() { corners = reset }

    /** Saves and then calls [onDone]. Does nothing while saving; nothing is written when the corners didn't change. */
    fun apply(onDone: () -> Unit) {
        if (saving || status != Status.Ready) return
        if (corners == start) { onDone(); return }
        saving = true; saveError = null
        val c = corners
        viewModelScope.launch {
            val result = withContext(NonCancellable + Dispatchers.IO) {
                try {
                    app.store.updatePage(docId, pageId) { p ->
                        if (side == CardSide.BACK) p.copy(back = p.back?.copy(corners = c)) else p.copy(corners = c)
                    }
                    null
                } catch (e: Exception) {
                    e
                }
            }
            saving = false
            if (result == null) onDone() else saveError = if (result is StorageException.NoSpace) EditMessage.StorageFull else EditMessage.SaveFailed
        }
    }
}
