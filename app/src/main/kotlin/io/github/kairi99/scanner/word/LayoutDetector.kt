// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import android.content.Context
import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import io.github.kairi99.scanner.IdleScheduler
import io.github.kairi99.scanner.IdleTimer
import io.github.kairi99.scanner.NoIdleScheduler
import io.github.kairi99.scanner.threadIdleScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One kept box from [nmsRows]: [cls] is the model's label id, [box] is x1 y1 x2 y2 in page pixels. */
class NmsRow(val cls: Int, val score: Float, val box: FloatArray)

const val LAYOUT_CLASSES = 23
const val LAYOUT_MIN_SCORE = 0.4f

/**
 * PP-DocLayout_plus-S label ids (the 23 classes; the ids the PC tools use for pictures 1, 16, 18, 20, 21, formula 7 and
 * table 8 match this list, which is not stored in the model file) -> [AreaKind]:
 * 0 paragraph_title HEADING; 11 doc_title TITLE; 1 image, 7 formula, 16 seal, 18 chart, 20 header_image, 21 footer_image PICTURE;
 * 8 table TABLE; everything else is text-like and TEXT (2 text, 3 number, 4 abstract, 5 content, 6 figure_title, 9 table_title,
 * 10 reference, 12 footnote, 13 header, 14 algorithm, 15 footer, 17 chart_title, 19 formula_number, 22 aside_text).
 * An id outside 0..22 is OTHER.
 */
fun kindOfLabel(id: Int): AreaKind = when (id) {
    0 -> AreaKind.HEADING
    11 -> AreaKind.TITLE
    1, 7, 16, 18, 20, 21 -> AreaKind.PICTURE
    8 -> AreaKind.TABLE
    in 0 until LAYOUT_CLASSES -> AreaKind.TEXT
    else -> AreaKind.OTHER
}

private fun iou(a: FloatArray, b: FloatArray): Double {
    val w = minOf(a[2], b[2]).toDouble() - maxOf(a[0], b[0]); val h = minOf(a[3], b[3]).toDouble() - maxOf(a[1], b[1])
    val i = if (w > 0 && h > 0) w * h else 0.0
    return i / ((a[2] - a[0]).toDouble() * (a[3] - a[1]) + (b[2] - b[0]).toDouble() * (b[3] - b[1]) - i)
}

/**
 * Same as `nms_rows` in tools/compare_layout.py (what the ONNX model did after its boxes): [boxes] is [N][4], [scores] is
 * [classes][N]. Per class keep scores above [scoreThr], best first (ties: lower index first), greedily keep a box unless its IoU
 * with a kept one is above [iouThr], at most [perClass]; then the best [keep] over all classes by score (stable, class then
 * index order for equal scores).
 */
fun nmsRows(
    boxes: Array<FloatArray>, scores: Array<FloatArray>,
    scoreThr: Float = 0.025f, iouThr: Double = 0.6, perClass: Int = 1000, keep: Int = 100,
): List<NmsRow> {
    val kept = mutableListOf<NmsRow>()
    for ((c, sc) in scores.withIndex()) {
        val order = sc.indices.filter { sc[it] > scoreThr }.sortedWith(compareBy({ -sc[it] }, { it }))
        val sel = mutableListOf<Int>()
        for (i in order) {
            if (sel.size >= perClass) break
            if (sel.all { iou(boxes[i], boxes[it]) <= iouThr }) sel += i
        }
        sel.mapTo(kept) { NmsRow(c, sc[it], boxes[it]) }
    }
    return kept.sortedByDescending { it.score }.take(keep) // sortedBy is stable, like Python's sort
}

/** Rows with a score of at least [minScore], as page-relative 0-1 boxes (clamped), in the rows' order. */
fun detectionsOf(rows: List<NmsRow>, pageW: Int, pageH: Int, minScore: Float = LAYOUT_MIN_SCORE): List<Detected> =
    rows.filter { it.score >= minScore }.mapNotNull { r ->
        val b = listOf(r.box[0] / pageW, r.box[1] / pageH, r.box[2] / pageW, r.box[3] / pageH).map { it.toDouble().coerceIn(0.0, 1.0) }
        if (b[2] > b[0] && b[3] > b[1]) Detected(kindOfLabel(r.cls), r.score.toDouble(), b) else null
    }

/**
 * Finds the areas of a straightened page with PP-DocLayout-S (assets/pp-doclayout-s.tflite). One shared instance: the model
 * loads on the first call, off the main thread, with 1 thread, and a [Mutex] lets one job run at a time. Input and
 * output follow tools/eval_layout.py and compare_layout.py: RGB, INTER_CUBIC resize to 480x480, (x/255 - mean) / std, and
 * scale_factor = [480/h, 480/w]; the model returns boxes in page pixels and scores per class, then [nmsRows] and minimum score 0.4.
 */
class LayoutDetector internal constructor(
    private val open: () -> LayoutModel,
    idle: IdleScheduler = NoIdleScheduler,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    constructor(context: Context, idle: IdleScheduler = threadIdleScheduler()) : this({ TfliteLayoutModel(context) }, idle)

    private val mutex = Mutex()
    private var model: LayoutModel? = null // guarded by mutex
    private val idleTimer = IdleTimer(idle) { releaseIfIdle() }

    /** The boxes at score 0.4 or more, relative to [page]. Throws on a failure (the caller then uses buildAreas(null, ...)). */
    suspend fun detect(page: Bitmap): List<Detected> = withModel { it.run(page) }

    internal suspend fun <T> withModel(block: (LayoutModel) -> T): T = try {
        mutex.withLock { withContext(dispatcher) { block(model ?: open().also { model = it }) } }
    } finally {
        idleTimer.touch() // the model is freed after 30 s without a job
    }

    /** Frees the model unless a job is running (it loads again on the next use). True when nothing was running. */
    fun releaseIfIdle(): Boolean {
        if (!mutex.tryLock()) return false
        try { model?.close(); model = null } finally { mutex.unlock() }
        return true
    }

    internal val isLoaded get() = model != null
}

internal interface LayoutModel : AutoCloseable {
    fun run(page: Bitmap): List<Detected>
}

private class TfliteLayoutModel(private val context: Context) : LayoutModel {
    private val interpreter: Interpreter = load()

    override fun close() = interpreter.close()

    override fun run(page: Bitmap): List<Detected> {
        val it = interpreter
        val w = page.width; val h = page.height
        val input = prepare(page)
        val scale = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).apply { putFloat(SIZE.toFloat() / h); putFloat(SIZE.toFloat() / w); rewind() }
        val boxesIdx = it.getOutputIndex(BOXES); val scoresIdx = it.getOutputIndex(SCORES)
        val boxesOut = Array(1) { Array(CANDIDATES) { FloatArray(4) } }
        val scoresOut = Array(1) { Array(LAYOUT_CLASSES) { FloatArray(CANDIDATES) } }
        val inputs = arrayOfNulls<Any>(2)
        inputs[it.getInputIndex("image")] = input; inputs[it.getInputIndex("scale_factor")] = scale
        it.runForMultipleInputsOutputs(inputs, mapOf(boxesIdx to boxesOut, scoresIdx to scoresOut))
        return detectionsOf(nmsRows(boxesOut[0], scoresOut[0]), w, h)
    }

    private fun load(): Interpreter {
        check(OpenCVLoader.initLocal()) { "OpenCV could not be loaded" }
        return Interpreter(FileUtil.loadMappedFile(context, MODEL_FILE), Interpreter.Options().apply { numThreads = 1 })
    }

    // NHWC float RGB, resized like Python's cv2.resize(..., INTER_CUBIC) and normalised with the ImageNet mean and std.
    private fun prepare(page: Bitmap): ByteBuffer {
        val rgba = Mat(); val rgb = Mat(); val small = Mat(); val f = Mat()
        try {
            Utils.bitmapToMat(page, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.resize(rgb, small, Size(SIZE.toDouble(), SIZE.toDouble()), 0.0, 0.0, Imgproc.INTER_CUBIC)
            small.convertTo(f, CvType.CV_32FC3, 1.0 / 255)
            val px = FloatArray(SIZE * SIZE * 3).also { f.get(0, 0, it) }
            for (i in px.indices) px[i] = (px[i] - MEAN[i % 3]) / STD[i % 3]
            return ByteBuffer.allocateDirect(px.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(px); it.rewind() }
        } finally {
            rgba.release(); rgb.release(); small.release(); f.release()
        }
    }

    private companion object {
        const val MODEL_FILE = "pp-doclayout-s.tflite"
        const val SIZE = 480
        const val CANDIDATES = 4789
        const val BOXES = "p2o.pd_op.divide.0.0"
        const val SCORES = "p2o.pd_op.concat.4.0"
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
