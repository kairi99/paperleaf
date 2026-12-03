// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import io.github.kairi99.scanner.detection.DocumentDetector
import io.github.kairi99.scanner.imaging.Mode
import io.github.kairi99.scanner.imaging.Quad
import java.io.ByteArrayInputStream
import java.io.IOException

/** Decoding or detection failed. [CapturePipeline] turns it into `detectionFailed = true`; the photo is still saved. */
class DetectionFailedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Largest decoded copy used for detection, in pixels. The full photo is never decoded. */
const val MAX_DETECTION_PIXELS = 2_000_000

/**
 * Android side of capture detection (no UI). Pass `jpegPageDetector::detect` to [CapturePipeline].
 *
 * It reads the JPEG's size first, decodes a copy of at most about [MAX_DETECTION_PIXELS] pixels (`inSampleSize`),
 * turns it by `exifRotation`, and runs `DocumentDetector.detect(copy, Mode.CAPTURE)`. The corners are relative
 * (0 to 1) to the **rotated** copy, which is the same as relative to the rotated full photo. Every bitmap it makes
 * is recycled, even on failure.
 *
 * [detector] must be the app's single shared [DocumentDetector]. It runs one detection at a time, so a capture
 * can make live detection wait (and the other way round) for the length of one detection.
 *
 * A failed decode or detection throws [DetectionFailedException] (the pipeline then saves the photo anyway and marks
 * `detectionFailed`); it never returns a guess.
 */
class JpegPageDetector(private val detector: DocumentDetector) {

    fun detect(jpegBytes: ByteArray, exifRotation: Int): Quad? {
        require(exifRotation in listOf(0, 90, 180, 270)) { "exifRotation must be 0, 90, 180 or 270: $exifRotation" }
        var decoded: Bitmap? = null
        var rotated: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw DetectionFailedException("Not a readable image")
            val options = BitmapFactory.Options().apply {
                inSampleSize = chooseInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DETECTION_PIXELS)
            }
            decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, options)
                ?: throw DetectionFailedException("The photo could not be decoded")
            rotated = if (exifRotation == 0) decoded else Bitmap.createBitmap(
                decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(exifRotation.toFloat()) }, true,
            )
            return detector.detect(rotated, Mode.CAPTURE).quad
        } catch (e: DetectionFailedException) {
            throw e
        } catch (e: Exception) {
            throw DetectionFailedException("Detection failed", e)
        } catch (e: OutOfMemoryError) { // a lost scan is worse than a missing outline
            throw DetectionFailedException("Not enough memory to detect the page", e)
        } finally {
            if (rotated !== decoded) rotated?.recycle()
            decoded?.recycle()
        }
    }

    companion object {
        /**
         * The rotation from the JPEG's own EXIF orientation tag, which is what photo viewers use. Missing, unreadable
         * or unknown gives 0. Only reads [jpegBytes]; nothing is changed. Task 5 must check on a phone that
         * CameraX writes this tag correctly.
         */
        fun readExifOrientation(jpegBytes: ByteArray): ExifOrientation = try {
            exifOrientation(
                ExifInterface(ByteArrayInputStream(jpegBytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
            )
        } catch (e: IOException) {
            ExifOrientation(0, false)
        }
    }
}
