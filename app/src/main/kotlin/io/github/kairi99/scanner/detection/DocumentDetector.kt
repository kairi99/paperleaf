/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
// Modified for this project in 2026: adapted from FairScan's ImageSegmentationService (commit 23870bd).
// Same model input and output handling (bilinear resize, NormalizeOp(127.5, 127.5), clamped 0-1 output,
// 0.5-thresholded mask). Changed: one model thread by default instead of two; no coroutines, logger or app classes; OpenCV and the model
// load when the detector is created and fail with IllegalStateException; one detection at a time and
// close() waits for it; the quad is returned relative (0-1) to the bitmap; the temporary Mat is released.
package io.github.kairi99.scanner.detection

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import io.github.kairi99.scanner.imaging.ImageSize
import io.github.kairi99.scanner.imaging.Mask
import io.github.kairi99.scanner.imaging.Mode
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.detectDocumentQuad
import io.github.kairi99.scanner.imaging.scaledTo
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.common.ops.NormalizeOp
import org.tensorflow.lite.support.image.ImageProcessor
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.support.image.ops.ResizeOp
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * [quad] has corners relative (0-1) to the analysed bitmap, or is null when no page was found.
 * [inferenceMs] is model input preparation plus the model run; [prepareMs] is only the preparation;
 * [totalMs] is the whole detect() call. All are whole milliseconds.
 */
data class DetectionResult(val quad: Quad?, val inferenceMs: Long, val totalMs: Long, val prepareMs: Long = 0)

/**
 * Default model threads. On the Redmi Note 11S, 1 thread kept 9.0-9.2 detections/s for 180 s, while 2 threads
 * fell from 8.9 to 5.1-5.2/s after about 30 s and 4 threads were slower (8.0/s) in 30 s runs.
 */
const val DEFAULT_DETECTION_THREADS = 1

/** [numThreads] (1-4) is how many threads the model may use. */
class DocumentDetector(context: Context, numThreads: Int = DEFAULT_DETECTION_THREADS) : AutoCloseable {

    private val lock = Any()
    private var interpreter: Interpreter? = null // null once closed
    private val maskHeight: Int
    private val maskWidth: Int

    init {
        require(numThreads in 1..4) { "numThreads must be 1 to 4: $numThreads" }
        if (!OpenCVLoader.initLocal()) throw IllegalStateException("OpenCV could not be loaded")
        val created = try {
            Interpreter(
                FileUtil.loadMappedFile(context, MODEL_FILE),
                Interpreter.Options().apply { this.numThreads = numThreads }
            )
        } catch (e: Exception) {
            throw IllegalStateException("The detection model could not be loaded", e)
        } catch (e: LinkageError) { // native library failed to load
            throw IllegalStateException("The detection model could not be loaded", e)
        }
        try {
            val shape = created.getOutputTensor(0).shape()
            check(shape.size == 4) { "unexpected model output shape: ${shape.contentToString()}" }
            maskHeight = shape[1]
            maskWidth = shape[2]
        } catch (e: Exception) {
            created.close()
            throw IllegalStateException("The detection model has an unexpected format", e)
        }
        interpreter = created
        Log.i(TAG, "Detection model loaded")
    }

    /** One detection at a time. Throws IllegalStateException after [close]. */
    fun detect(bitmap: Bitmap, mode: Mode): DetectionResult = synchronized(lock) {
        val start = System.nanoTime()
        val interpreter = checkNotNull(interpreter) { "DocumentDetector is closed" }
        val processor = ImageProcessor.Builder()
            .add(ResizeOp(maskHeight, maskWidth, ResizeOp.ResizeMethod.BILINEAR))
            .add(NormalizeOp(127.5f, 127.5f))
            .build()
        val tensorImage = TensorImage(DataType.FLOAT32).apply { load(bitmap) }
        val input = processor.process(tensorImage)
        val prepareMs = (System.nanoTime() - start) / 1_000_000
        val output = ByteBuffer.allocateDirect(4 * maskHeight * maskWidth).order(ByteOrder.nativeOrder())
        interpreter.run(input.tensorBuffer.buffer, output)
        val inferenceMs = (System.nanoTime() - start) / 1_000_000

        val mask = ProbabilityMask(readProbabilities(output), maskWidth, maskHeight)
        // The frame's luma, so the outline can be snapped to the paper's real edges
        val rgba = Mat()
        val gray = Mat()
        val quad = try {
            val hasLuma = try {
                Utils.bitmapToMat(bitmap, rgba)
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
                true
            } catch (e: Exception) { false } // unusual bitmap format: the outline just keeps the mask edges
            detectDocumentQuad(mask, ImageSize(bitmap.width, bitmap.height), mode, if (hasLuma) gray else null)
                ?.scaledTo(maskWidth.toDouble(), maskHeight.toDouble(), 1.0, 1.0)
        } finally {
            mask.release()
            rgba.release()
            gray.release()
        }
        DetectionResult(quad, inferenceMs, (System.nanoTime() - start) / 1_000_000, prepareMs)
    }

    /** Waits for a running detection, then frees the model. Safe to call more than once. */
    override fun close() {
        synchronized(lock) {
            interpreter?.close()
            interpreter = null
        }
    }

    private fun readProbabilities(buffer: ByteBuffer): FloatArray {
        buffer.rewind()
        val values = FloatArray(maskWidth * maskHeight)
        buffer.asFloatBuffer().get(values)
        for (i in values.indices) values[i] = values[i].coerceIn(0f, 1f)
        return values
    }

    /** The model output as a Mask; the Mat made by [toMat] is kept so [release] can free it. */
    private class ProbabilityMask(
        private val probabilities: FloatArray, override val width: Int, override val height: Int
    ) : Mask {
        private val mats = mutableListOf<Mat>()

        override fun toMat(): Mat {
            val bytes = ByteArray(width * height) { if (probabilities[it] >= 0.5f) 255.toByte() else 0 }
            return Mat(height, width, CvType.CV_8UC1).also {
                it.put(0, 0, bytes)
                mats += it
            }
        }

        /** 8-bit probabilities, so the outline can be placed at the EDGE_LEVEL (0.9) contour with sub-pixel precision. */
        override fun toProbabilityMat(): Mat {
            val bytes = ByteArray(width * height) { Math.round(probabilities[it] * 255f).toByte() }
            return Mat(height, width, CvType.CV_8UC1).also {
                it.put(0, 0, bytes)
                mats += it
            }
        }

        fun release() = mats.forEach { it.release() }
    }

    private companion object {
        const val TAG = "DocumentDetector"
        const val MODEL_FILE = "fairscan-segmentation-model.tflite"
    }
}
