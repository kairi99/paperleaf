// SPDX-License-Identifier: GPL-3.0-or-later
// Camera setup for the scan screen.
package io.github.kairi99.scanner.camera

import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaActionSound
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.ZoomState
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import io.github.kairi99.scanner.detection.DetectionResult
import io.github.kairi99.scanner.detection.DocumentDetector
import io.github.kairi99.scanner.detection.OutlineFilter
import io.github.kairi99.scanner.detection.OutlineSpace
import io.github.kairi99.scanner.detection.OutlineStep
import io.github.kairi99.scanner.detection.analyzeFrame
import io.github.kairi99.scanner.detection.lerpQuad
import io.github.kairi99.scanner.detection.mapQuadToView
import io.github.kairi99.scanner.detection.planOutline
import io.github.kairi99.scanner.imaging.Mode
import io.github.kairi99.scanner.imaging.Quad
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Size of the bitmap that was analysed (after cropping) and how far it must be turned to be upright. */
class FrameGeometry(val width: Int, val height: Int, val rotationDegrees: Int) {
    fun differsFrom(o: FrameGeometry?) = o == null || o.width != width || o.height != height || o.rotationDegrees != rotationDegrees
}

/**
 * What the outline layer draws. [source] and [geometry] are the shown corners as detected, so a draw at a different
 * view size can map them again. [from] and [to] are view pixels in [space]; [progress] is null when there is nothing
 * to animate. Each animation gets its own Animatable, so a new result is never drawn with an old progress.
 */
class Outline(
    val source: Quad, val geometry: FrameGeometry, val space: OutlineSpace,
    val from: Quad, val to: Quad, val progress: Animatable<Float, AnimationVector1D>?,
)

private class FrameInfo(val detection: DetectionResult, val geometry: FrameGeometry)

/**
 * The CameraX side of the camera screen: preview, analysis and photo, bound to [activity]'s lifecycle. One instance
 * per screen showing; call [release] when it leaves. Everything except [analyze] runs on the main thread.
 *
 * No ViewPort is used, so Preview, ImageAnalysis and ImageCapture all deliver the full 4:3 camera frame (PreviewView
 * FILL_CENTER only decides what part of it is visible). A binding is made again only when the display rotation
 * changes (the target rotation of the three use cases); a view size change needs no new binding, because outlines
 * are mapped to the view at draw time. Each
 * binding has a generation from [CameraViewModel.bind]; its analyzer carries it, so a result that arrives after a
 * newer binding, after [stop], or after [release] is dropped on the analysis thread and again on the main thread.
 */
class CameraBinding(private val activity: ComponentActivity, private val vm: CameraViewModel) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor() // the only thread that runs detection
    @Volatile private var closing = false
    private val outlineFilter = OutlineFilter(SystemClock::elapsedRealtime)
    private val shutterSound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } // loaded once, released with the screen
    private var lastGeometry: FrameGeometry? = null

    private var provider: ProcessCameraProvider? = null
    private var providerRequested = false
    var previewView: PreviewView? = null; private set
    private var analysis: ImageAnalysis? = null
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var observedState: LiveData<CameraState>? = null
    private var observedZoom: LiveData<ZoomState>? = null
    private var started = false // between onStart and onStop of the screen
    private var retries = 0

    private val stateObserver = Observer<CameraState> { state ->
        vm.cameraReady = state.type == CameraState.Type.OPEN
        vm.cameraProblem = state.error != null
    }
    private val zoomObserver = Observer<ZoomState> { z ->
        vm.minZoom = z.minZoomRatio; vm.maxZoom = z.maxZoomRatio; vm.zoom = z.zoomRatio
    }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) = bindIfNeeded()
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
    }

    init {
        activity.getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, mainHandler)
    }

    fun attach(view: PreviewView) {
        previewView = view
        bindIfNeeded()
    }

    /** The screen is visible: bind (or bind again). */
    fun start() {
        started = true
        retries = 0
        bindIfNeeded()
    }

    /** The screen is no longer visible: stop analysing and forget the binding, so results still in flight are dropped. */
    fun stop() {
        started = false
        observedState?.removeObserver(stateObserver)
        observedState = null
        observedZoom?.removeObserver(zoomObserver)
        observedZoom = null
        analysis?.clearAnalyzer()
        analysis = null; imageCapture = null; camera = null
        vm.unbind()
        provider?.unbindAll()
    }

    fun release() {
        closing = true
        stop()
        mainHandler.removeCallbacksAndMessages(null)
        activity.getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        shutterSound.release()
        executor.shutdown() // the shared detector is not closed here: it belongs to the app
    }

    fun setTorch(on: Boolean) {
        vm.torchOn = on
        camera?.cameraControl?.enableTorch(on)
    }

    /** Pinch or pill: zooms preview, analysis and photo together (CameraX crops the sensor for all of them). */
    fun setZoom(ratio: Float) {
        val z = clampZoom(ratio, vm.minZoom, vm.maxZoom)
        if (!zoomChanged(z, vm.zoom)) return
        vm.zoom = z
        camera?.cameraControl?.setZoomRatio(z)
    }

    fun bindIfNeeded() {
        val view = previewView ?: return
        val display = view.display ?: return
        val detector = vm.detector
        if (closing || !started || detector == null || !view.isAttachedToWindow) return
        val cameraProvider = provider
        if (cameraProvider == null) {
            requestProvider()
            return
        }
        val rotation = display.rotation
        val gen = vm.bind(listOf(rotation)) ?: return // already bound for this rotation
        try {
            if (!cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) throw IllegalStateException("no back camera")
            observedState?.removeObserver(stateObserver)
            observedZoom?.removeObserver(zoomObserver)
            analysis?.clearAnalyzer()
            cameraProvider.unbindAll()
            vm.outline = null

            val ratio43 = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            val preview = Preview.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio43).build())
                .setTargetRotation(rotation)
                .build().also { it.surfaceProvider = view.surfaceProvider }
            val newAnalysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setAspectRatioStrategy(ratio43)
                        .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setTargetRotation(rotation)
                .build()
            newAnalysis.setAnalyzer(executor) { proxy -> analyze(proxy, gen, detector) }
            val newCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio43).build())
                .setTargetRotation(rotation)
                .build()
            val bound = cameraProvider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, newAnalysis, newCapture)
            logShapeMismatch(preview, newAnalysis)
            analysis = newAnalysis
            imageCapture = newCapture
            camera = bound
            vm.photoTaker = ::takePhoto
            vm.hasFlash = bound.cameraInfo.hasFlashUnit()
            if (vm.torchOn && vm.hasFlash) bound.cameraControl.enableTorch(true)
            if (zoomChanged(vm.zoom, 1f)) bound.cameraControl.setZoomRatio(vm.zoom) // a new binding (rotation) keeps the zoom
            observedZoom = bound.cameraInfo.zoomState.also { it.observe(activity, zoomObserver) }
            vm.cameraProblem = false
            retries = 0
            observedState = bound.cameraInfo.cameraState.also { it.observe(activity, stateObserver) }
        } catch (e: Exception) {
            vm.bindFailed(gen) // forget the key, so the same view size can be tried again
            vm.cameraProblem = true
            if (retries++ < MAX_RETRIES) mainHandler.postDelayed({ bindIfNeeded() }, RETRY_MS) // e.g. the camera was busy a moment
        }
    }

    /** Records once per binding when the preview and the analysis frames are not the same shape (outline would be off). */
    private fun logShapeMismatch(preview: Preview, analysis: ImageAnalysis) {
        val p = preview.resolutionInfo ?: return
        val a = analysis.resolutionInfo ?: return
        val differ = shapesDiffer(p.resolution.width, p.resolution.height, p.rotationDegrees, a.resolution.width, a.resolution.height, a.rotationDegrees)
        if (differ) {
            Log.w(TAG, "Preview ${p.resolution} (rotation ${p.rotationDegrees}) and analysis ${a.resolution} (rotation ${a.rotationDegrees}) differ in shape by more than 1%")
        }
    }

    private fun requestProvider() {
        if (providerRequested) return
        providerRequested = true
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (closing) return@addListener
            try {
                provider = future.get()
                bindIfNeeded()
            } catch (e: Exception) {
                providerRequested = false
                vm.cameraProblem = true
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    // ---- photo ----

    /**
     * Writes a photo into [file] with CameraX's own EXIF orientation. Throws when the camera cannot take it. The photo
     * is the full 4:3 camera image (no ViewPort crop), so its width and height must be 4:3, not the screen's shape:
     * the phone must check this (Task 7). Zoom does not change this: CameraX zooms by cropping the sensor region of the
     * camera itself, so preview, analysis and photo all show the same zoomed 4:3 frame. Auto-capture edges, "Move back" and corners are those of the full camera
     * frame, which can reach slightly outside the visible preview.
     */
    private suspend fun takePhoto(file: File) {
        val capture = imageCapture ?: throw IllegalStateException("camera not ready")
        previewView?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) // light tick
        vm.blink()
        if (shouldPlayShutterSound(activity.getSystemService(AudioManager::class.java).ringerMode, Build.VERSION.SDK_INT >= 33 && MediaActionSound.mustPlayShutterSound())) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
        suspendCancellableCoroutine { cont ->
            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(activity),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) = cont.resume(Unit)
                    override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
                },
            )
        }
    }

    // ---- frames (analysis thread) ----

    private fun analyze(proxy: ImageProxy, gen: Int, detector: DocumentDetector) {
        // Not while a page is being saved, after a newer binding, or after the screen stopped.
        if (closing || vm.capturing || !vm.isCurrent(gen)) {
            proxy.close()
            return
        }
        var info: FrameInfo? = null
        try {
            analyzeFrame(proxy, { frame ->
                detectFrame(detector, frame).also { info = it }.detection
            }, {
                mainHandler.post { if (!closing) onResult(gen, null, null) } // a failed frame counts as "no page"
            })?.let {
                val done = info
                if (done != null) mainHandler.post { if (!closing) onResult(gen, done.detection.quad, done.geometry) }
            }
        } catch (e: CancellationException) {
            // cancelled while shutting down; the frame is already closed
        }
    }

    private fun detectFrame(detector: DocumentDetector, frame: ImageProxy): FrameInfo {
        val full = frame.toBitmap() // for RGBA frames: neither crops nor rotates
        var cropped: Bitmap? = null
        try {
            val rect = frame.cropRect
            check(!rect.isEmpty && rect.left >= 0 && rect.top >= 0 && rect.right <= full.width && rect.bottom <= full.height) {
                "crop rectangle $rect does not fit the ${full.width}x${full.height} frame"
            }
            val covers = rect.left == 0 && rect.top == 0 && rect.width() == full.width && rect.height() == full.height
            val input = if (covers) full else Bitmap.createBitmap(full, rect.left, rect.top, rect.width(), rect.height()).also { cropped = it }
            return FrameInfo(detector.detect(input, Mode.LIVE_ANALYSIS), FrameGeometry(input.width, input.height, frame.imageInfo.rotationDegrees))
        } finally {
            cropped?.recycle()
            full.recycle()
        }
    }

    // ---- results (main thread) ----

    private fun onResult(gen: Int, quad: Quad?, geometry: FrameGeometry?) {
        val update = vm.onResult(gen, quad) ?: return // from an older binding
        // Only the drawn outline is smoothed; auto-capture and the shutter got the raw quads inside vm.onResult
        if (geometry == null || geometry.differsFrom(lastGeometry)) outlineFilter.reset()
        lastGeometry = geometry
        val drawn = outlineFilter.filter(update.shown)
        vm.outline = if (geometry == null) null else nextOutline(drawn, geometry)
    }

    /** Chooses between hiding, showing at once and moving from the outline as drawn right now. */
    private fun nextOutline(quad: Quad?, g: FrameGeometry): Outline? {
        val view = previewView
        val vw = view?.width ?: 0
        val vh = view?.height ?: 0
        if (quad == null || vw <= 0 || vh <= 0) return null
        val space = OutlineSpace(g.width, g.height, g.rotationDegrees, vw, vh)
        val target = mapQuadToView(quad, g.width, g.height, g.rotationDegrees, vw, vh)
        val old = vm.outline
        val now = old?.let { lerpQuad(it.from, it.to, (it.progress?.value ?: 1f).toDouble()) }
        return when (val step = planOutline(now, old?.space, target, space)) {
            OutlineStep.Hide -> null
            OutlineStep.ShowNow -> Outline(quad, g, space, target, target, null)
            is OutlineStep.Move -> Outline(quad, g, space, step.from, step.to, Animatable(0f))
        }
    }

    private companion object {
        const val TAG = "PaperleafCamera"
        const val MAX_RETRIES = 5
        const val RETRY_MS = 1000L
    }
}

/** True when two frames, each turned upright by its rotation, differ in aspect ratio by more than 1%. */
fun shapesDiffer(aw: Int, ah: Int, aRotation: Int, bw: Int, bh: Int, bRotation: Int): Boolean {
    if (aw <= 0 || ah <= 0 || bw <= 0 || bh <= 0) return false
    fun ratio(w: Int, h: Int, r: Int) = if (r % 180 == 90) h.toDouble() / w else w.toDouble() / h
    val a = ratio(aw, ah, aRotation)
    val b = ratio(bw, bh, bRotation)
    return kotlin.math.abs(a / b - 1.0) > 0.01
}
