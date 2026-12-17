// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.render.PageUnavailableException
import io.github.kairi99.scanner.capture.CaptureResult
import io.github.kairi99.scanner.capture.JpegPageDetector
import io.github.kairi99.scanner.detection.DocumentDetector
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.filters.PageFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** Hands over the photo: writes a JPEG (with its EXIF orientation) into the file, or throws. */
typealias PhotoTaker = suspend (File) -> Unit

/** The saved page for the reveal: [original] is shown below the sweeping bar, [filtered] above it. */
class Reveal(val kind: RevealKind, val id: Int, val original: ImageBitmap?, val filtered: ImageBitmap)

/**
 * One camera session: the pages taken since the screen opened. Survives screen rotation. It owns the plain
 * [CameraSessionState] and does all file and storage work off the main thread. Compose state changes on the main thread.
 *
 * **Capture flow.** The shutter or auto-capture calls [startCapture]: the photo goes to a temporary file in cacheDir
 * (so CameraX writes the EXIF orientation), the bytes are read on [Dispatchers.IO], the pipeline stores them and
 * finds the corners, and the temporary file is deleted whatever happens. Only then does the page count go up and the
 * thumbnail change. Failures leave the pages as they were.
 */
class CameraViewModel(private val app: PaperleafApp, private val mode: CameraMode = CameraMode.New) : ViewModel() {
    private val state = CameraSessionState(SystemClock::elapsedRealtime, app.autoCaptureSetting, mode = mode)

    var ui by mutableStateOf(state.ui()); private set
    var outline by mutableStateOf<Outline?>(null)
    var thumbnail by mutableStateOf<ImageBitmap?>(null); private set
    var thumbnailLoading by mutableStateOf(false); private set
    var reveal by mutableStateOf<Reveal?>(null); private set
    var blinks by mutableIntStateOf(0); private set // each step is one white blink over the preview
    var thumbBounds by mutableStateOf<Rect?>(null) // where the reveal lands
    var detectorReady by mutableStateOf(false); private set
    var setupFailed by mutableStateOf(false); private set
    var cameraProblem by mutableStateOf(false)
    var cameraReady by mutableStateOf(false)
    var hasFlash by mutableStateOf(false)
    var torchOn by mutableStateOf(false)
    var zoom by mutableStateOf(1f) // starts at 1x with each new session (screen opening)
    var maxZoom by mutableStateOf(1f)
    var minZoom by mutableStateOf(1f)

    /** Set by the binding of the screen that is showing; null otherwise. */
    @Volatile var detector: DocumentDetector? = null; private set
    var photoTaker: PhotoTaker? = null

    init {
        viewModelScope.launch {
            // Off the main thread: loads the model; also removes temporary photos left by an earlier session.
            val ready = withContext(Dispatchers.IO) {
                app.cacheDir.listFiles { f -> f.name.startsWith(TEMP_PREFIX) }?.forEach { it.delete() }
                try { app.detector } catch (e: Exception) { null }
            }
            if (mode is CameraMode.Add) { // the count carries on from the document's pages; a missing document fails at the first save
                val pages = withContext(Dispatchers.IO) { try { app.store.get(mode.docId).pages.size } catch (e: Exception) { null } }
                if (pages != null) { state.existingPages(pages); refresh() }
            }
            detector = ready
            setupFailed = ready == null
            detectorReady = ready != null
        }
    }

    val capturing get() = state.capturing

    /** The document and last page of this session, or null before the first page is saved. */
    fun doneTarget(): Pair<String, String>? = state.docId?.let { d -> state.latestPageId?.let { d to it } }
    fun isCurrent(gen: Int) = state.isCurrent(gen)

    fun bind(key: List<Int>): Int? = state.bind(key).also { if (it != null) refresh() }
    fun bindFailed(gen: Int) = state.bindFailed(gen)
    fun unbind() { state.unbind(); reveal = null; outline = null; cameraReady = false; photoTaker = null; refresh() }

    /** Close or Back: true when the screen may leave now; during a save it leaves afterwards ([CameraUi.leave]). */
    fun requestClose() = state.requestClose().also { refresh() }

    fun setCardMode(on: Boolean) { state.setCardMode(on); refresh() }
    fun setAuto(auto: Boolean) { state.setAuto(auto); refresh() }
    fun clearMessage(id: Int) { state.clearMessage(id); refresh() }

    /** A detection result (main thread). Returns nothing; may start a capture. */
    fun onResult(gen: Int, quad: Quad?): FrameUpdate? {
        val update = state.onResult(gen, quad) ?: return null
        refresh()
        if (update.fire) runCapture()
        return update
    }

    fun onShutter() {
        if (state.manualShutter()) { refresh(); runCapture() }
    }

    private fun refresh() { ui = state.ui(); if (state.reveal == RevealKind.None) reveal = null }

    /** Android's animations are switched off (Settings > Accessibility > Remove animations). */
    private fun reducedMotion() = Settings.Global.getFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    /** At the shutter moment (main thread). */
    fun blink() { if (!reducedMotion()) blinks++ }

    /** The reveal animation ended (or was dropped) on the screen. */
    fun endReveal(id: Int) { state.endReveal(id); refresh() }

    private fun runCapture() {
        val taker = photoTaker
        val docId = state.docId // the first page creates the document; later pages join it
        val kind = state.captureKind
        viewModelScope.launch {
            val file = File(app.cacheDir, "$TEMP_PREFIX${UUID.randomUUID()}.jpg")
            var result: CaptureResult? = null
            try {
                if (taker == null) throw IllegalStateException("camera not ready")
                taker(file)
                result = withContext(Dispatchers.IO) {
                    val bytes = file.readBytes()
                    val rotation = JpegPageDetector.readExifOrientation(bytes).rotation
                    if (mode is CameraMode.Retake) app.pipeline.retake(mode.docId, mode.pageId, mode.side, bytes, rotation)
                    else when (kind) {
                        is CaptureKind.CardBack -> app.pipeline.captureBack(docId!!, kind.pageId, bytes, rotation)
                        else -> app.pipeline.capture(docId, bytes, rotation, idCard = kind == CaptureKind.CardFront)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                result = null // never claim a page was saved
            } catch (e: OutOfMemoryError) {
                result = null
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            }
            state.endCapture(result, reducedMotion())
            refresh()
            if (result is CaptureResult.Saved && mode !is CameraMode.Retake) {
                val kind = state.reveal
                val id = state.revealId
                launch { if (kind != RevealKind.None) loadReveal(result, kind, id) } // never delays the shutter or the thumbnail
                loadThumbnail(result)
            }
        }
    }

    /** Renders both looks of the page; skips the reveal silently when it fails or is not ready in 1.5 s. */
    private suspend fun loadReveal(saved: CaptureResult.Saved, kind: RevealKind, id: Int) {
        val images = try {
            withTimeoutOrNull(REVEAL_WAIT_MS) {
                val original = if (kind == RevealKind.Full) app.renderer.preview(saved.document.id, saved.page, REVEAL_SIDE, PageFilter.ORIGINAL) else null
                original to app.renderer.preview(saved.document.id, saved.page, REVEAL_SIDE)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { null }
        catch (e: OutOfMemoryError) { null }
        if (images == null) { endReveal(id); return }
        if (state.revealId == id && state.reveal != RevealKind.None) reveal = Reveal(kind, id, images.first?.asImageBitmap(), images.second.asImageBitmap())
    }

    private suspend fun loadThumbnail(saved: CaptureResult.Saved) {
        thumbnailLoading = true
        val bitmap = try { app.renderer.preview(saved.document.id, saved.page, 256) } catch (e: PageUnavailableException) { null } finally { thumbnailLoading = false }
        if (state.ui().pageCount == saved.document.pages.size) thumbnail = bitmap?.asImageBitmap() // an older page's thumbnail must not replace a newer one
    }

    /** Back from Edit: the page may have been cropped or filtered there, so show it as it is stored now (the renderer's cache is keyed on the edit). */
    fun refreshThumbnail() {
        val (docId, pageId) = doneTarget() ?: return
        if (mode is CameraMode.Retake) return
        viewModelScope.launch {
            thumbnailLoading = true
            val bitmap = try {
                val page = withContext(Dispatchers.IO) { app.store.get(docId) }.pages.firstOrNull { it.id == pageId } ?: return@launch
                app.renderer.preview(docId, page, 256)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { return@launch } // keep the old thumbnail
            finally { thumbnailLoading = false }
            if (doneTarget()?.second == pageId) thumbnail = bitmap.asImageBitmap() // a newer capture's thumbnail wins
        }
    }

    private companion object {
        const val TEMP_PREFIX = "capture-"
        const val REVEAL_SIDE = 720
        const val REVEAL_WAIT_MS = 1500L
    }
}
