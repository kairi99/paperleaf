// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import io.github.kairi99.scanner.capture.exifOrientation
import io.github.kairi99.scanner.export.PdfJpeg
import io.github.kairi99.scanner.export.WatermarkSpec
import io.github.kairi99.scanner.export.drawWatermark
import io.github.kairi99.scanner.export.pageSizeFor
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.imaging.filters.applyFilter
import io.github.kairi99.scanner.imaging.render.PxBox
import io.github.kairi99.scanner.imaging.render.OCR_MAX_LONG_SIDE
import io.github.kairi99.scanner.imaging.render.cardPageLayout
import io.github.kairi99.scanner.imaging.render.renderOcrInput
import io.github.kairi99.scanner.imaging.render.paperSizeForRegion
import io.github.kairi99.scanner.imaging.render.renderSide
import io.github.kairi99.scanner.signature.StoredSignature
import io.github.kairi99.scanner.signature.resolveSignatures
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A page could not be shown (photo missing or unreadable, or no memory). The message is plain text a screen can show. */
class PageUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The one place that turns a saved page into pixels: straightened with its corners, turned, filtered, and (for an ID
 * card) both sides placed on one paper page. Used for thumbnails, Pages, Edit and Document. Original photos are only
 * read, never changed.
 *
 * Threads: decoding and file work run on [Dispatchers.IO], pixel work on [Dispatchers.Default], and at most [maxJobs]
 * renders run at once (the rest wait). Memory: every Bitmap and Mat made here is released, also on failure, except the
 * returned Bitmap, which belongs to the caller (it may be held by Compose, so it is never recycled here).
 * [country] is the paper region for ID cards: the app language's country, else the phone's (see PaperleafApp).
 */
class PageRenderer(
    private val store: DocumentStore,
    cacheDir: File,
    maxJobs: Int = 2,
    private val country: () -> String = { "" },
    private val watermarkTypeface: () -> Typeface = { Typeface.DEFAULT_BOLD },
    private val savedSignatures: () -> List<StoredSignature> = { emptyList() },
) {
    private val dir = File(cacheDir, "previews")
    private val limiter = JobLimiter(maxJobs)

    /**
     * The page as a Bitmap whose long side is at most [maxLongSide] (never scaled up), shown with [filter]. Cached as
     * `previews/<pageId>-<previewKey>-<maxLongSide>-<filter>.jpg`. Placed signatures are drawn after the filter unless
     * [withSignatures] is false (OCR, layout and Word pictures use the page without them). Throws [PageUnavailableException] when it can't be made.
     */
    suspend fun preview(docId: String, page: StoredPage, maxLongSide: Int, filter: PageFilter = page.filter, withSignatures: Boolean = true): Bitmap {
        require(maxLongSide > 0) { "maxLongSide must be positive" }
        require(page.id.matches(SAFE_ID)) { "page id is not a plain id" }
        val shown = if (withSignatures) page else page.copy(signatures = emptyList())
        val key = previewKey(shown)
        val file = File(dir, "${page.id}-$key-$maxLongSide-${filter.name}.jpg")
        readCache(file)?.let { return it }
        return limiter.run {
            readCache(file) ?: try {
                val bitmap = build(docId, shown, maxLongSide, filter)
                writeCache(file, page.id, key, bitmap)
                bitmap
            } catch (e: CancellationException) {
                throw e
            } catch (e: PageUnavailableException) {
                throw e
            } catch (e: Exception) { // IO, OpenCV and bad saved values: shown as a message, never a crash
                throw PageUnavailableException("This page could not be shown", e)
            } catch (e: OutOfMemoryError) {
                throw PageUnavailableException("Not enough memory to show this page", e)
            }
        }
    }

    /**
     * The page as JPEG bytes for a PDF: the page's filter, long side at 200 dpi of its PDF page size (at most 3000 px), quality 85.
     * With [watermark], it is drawn on the finished page just before the JPEG is made (OCR never gets one).
     * With [asImage] (an Image export): full resolution with the long side at most 4000 px, quality 92.
     * Rendered straight to bytes (the preview cache is not used); the Bitmaps are released here. Throws [PageUnavailableException].
     */
    suspend fun exportJpeg(docId: String, page: StoredPage, watermark: WatermarkSpec? = null, asImage: Boolean = false): PdfJpeg {
        require(page.id.matches(SAFE_ID)) { "page id is not a plain id" }
        return limiter.run {
            try {
                var bmp = build(docId, page, if (asImage) IMAGE_MAX_LONG_SIDE else EXPORT_MAX_LONG_SIDE, page.filter)
                try {
                    val hint = if (page.idCard) paperSizeForRegion(country()) else null
                    val (wPt, hPt) = pageSizeFor(bmp.width, bmp.height, hint)
                    val target = if (asImage) IMAGE_MAX_LONG_SIDE else min(EXPORT_MAX_LONG_SIDE.toDouble(), max(wPt, hPt) / 72.0 * EXPORT_DPI).roundToInt()
                    val long = max(bmp.width, bmp.height)
                    if (long > target) {
                        val s = target.toDouble() / long
                        val scaled = bmp.scale(max(1, (bmp.width * s).roundToInt()), max(1, (bmp.height * s).roundToInt()))
                        if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
                    }
                    if (watermark != null) {
                        if (!bmp.isMutable) { val copy = bmp.copy(Bitmap.Config.ARGB_8888, true); bmp.recycle(); bmp = copy }
                        drawWatermark(Canvas(bmp), bmp.width, bmp.height, watermark, watermarkTypeface())
                    }
                    withContext(Dispatchers.IO) {
                        val bytes = java.io.ByteArrayOutputStream()
                        if (!bmp.compress(Bitmap.CompressFormat.JPEG, if (asImage) IMAGE_QUALITY else EXPORT_QUALITY, bytes)) throw IOException("JPEG compress failed")
                        PdfJpeg(bytes.toByteArray(), bmp.width, bmp.height)
                    }
                } finally {
                    bmp.recycle()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PageUnavailableException) {
                throw e
            } catch (e: Exception) {
                throw PageUnavailableException("This page could not be exported", e)
            } catch (e: OutOfMemoryError) {
                throw PageUnavailableException("Not enough memory to export this page", e)
            }
        }
    }

    /**
     * The greyscale image OCR reads for one side (0 front, 1 ID card back): straightened and turned, long side at most 1754
     * px (the size OCR was measured at) and enhanced the same way, whatever the page's filter. A Mat the caller releases. Waits for a render slot like [preview]. Throws
     * [PageUnavailableException] when it can't be made.
     */
    suspend fun ocrInput(docId: String, page: StoredPage, side: Int): Mat {
        val s = if (side == 1) page.back?.takeIf { page.idCard } ?: throw PageUnavailableException("This page has no back") else null
        return limiter.run {
            try {
                check(OpenCVLoader.initLocal()) { "OpenCV could not be loaded" }
                val photo = s?.photo ?: page.photo
                val corners = if (s != null) s.corners else page.corners
                val upright = withContext(Dispatchers.IO) { decodeUpright(store.photoFile(docId, photo), OCR_MAX_LONG_SIDE) }
                try {
                    withContext(Dispatchers.Default) { renderOcrInput(upright, corners, s?.rotation ?: page.rotation) }
                } finally {
                    upright.release()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PageUnavailableException) {
                throw e
            } catch (e: Exception) {
                throw PageUnavailableException("This page could not be read", e)
            } catch (e: OutOfMemoryError) {
                throw PageUnavailableException("Not enough memory to read this page", e)
            }
        }
    }

    // A missing or corrupt cache file is just made again.
    private suspend fun readCache(file: File): Bitmap? = withContext(Dispatchers.IO) {
        if (file.length() <= 0) return@withContext null
        try { BitmapFactory.decodeFile(file.path) } catch (e: OutOfMemoryError) { null }
            ?: run { file.delete(); null }
    }

    private suspend fun build(docId: String, page: StoredPage, maxLongSide: Int, filter: PageFilter): Bitmap {
        check(OpenCVLoader.initLocal()) { "OpenCV could not be loaded" } // cheap when already loaded
        val back = page.back?.takeIf { page.idCard }
        var page1: Mat? = null
        var side2: Mat? = null
        try {
            page1 = renderFile(docId, page.photo, page.corners, page.rotation, maxLongSide)
            if (page.idCard && back != null) side2 = renderFile(docId, back.photo, back.corners, back.rotation, maxLongSide)
            val front = page1
            val back2 = side2
            return withContext(Dispatchers.Default) {
                val composed = if (page.idCard) composeCard(front, back2, maxLongSide) else front.clone()
                var filtered: Mat? = null
                var scaled: Mat? = null
                try {
                    filtered = applyFilter(composed, filter)
                    scaled = scaleDown(filtered, maxLongSide)
                    toBitmap(scaled).also { bmp ->
                        try { drawPlaced(bmp, page) } catch (e: Throwable) { bmp.recycle(); throw e }
                    }
                } finally {
                    composed.release(); filtered?.release(); scaled?.release()
                }
            }
        } finally {
            page1?.release(); side2?.release()
        }
    }

    // Signatures go on the finished, filtered page (the watermark, in exportJpeg, goes on top of them).
    private fun drawPlaced(bmp: Bitmap, page: StoredPage) {
        if (page.signatures.isEmpty()) return
        val items = resolveSignatures(page, savedSignatures())
        if (items.isNotEmpty()) drawSignatures(Canvas(bmp), bmp.width, bmp.height, items)
    }

    /** Decodes one photo (IO), then straightens and turns it (Default). Returns a Mat the caller releases. */
    private suspend fun renderFile(docId: String, photo: String, corners: List<Double>?, rotation: Int, maxLongSide: Int): Mat {
        val upright = withContext(Dispatchers.IO) { decodeUpright(store.photoFile(docId, photo), maxLongSide) }
        try {
            return withContext(Dispatchers.Default) { renderSide(upright, corners, rotation) }
        } finally {
            upright.release()
        }
    }

    private fun decodeUpright(file: File, maxLongSide: Int): Mat {
        if (!file.isFile) throw PageUnavailableException("The original photo is missing")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw PageUnavailableException("The original photo can't be read")
        val exif = exifOrientation(ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED))
        var decoded: Bitmap? = null
        var upright: Bitmap? = null
        var rgba: Mat? = null
        try {
            decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = decodeSampleSize(bounds.outWidth, bounds.outHeight, maxLongSide)
            }) ?: throw PageUnavailableException("The original photo can't be read")
            upright = if (exif.rotation == 0 && !exif.mirrored) decoded else {
                // The mirror comes first, then the turn (the order exifOrientation() assumes).
                val m = Matrix().apply { if (exif.mirrored) postScale(-1f, 1f); postRotate(exif.rotation.toFloat()) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
            }
            rgba = Mat().also { Utils.bitmapToMat(upright, it) }
            return Mat().also { Imgproc.cvtColor(rgba, it, Imgproc.COLOR_RGBA2BGR) }
        } finally {
            if (upright !== decoded) upright?.recycle()
            decoded?.recycle()
            rgba?.release()
        }
    }

    /** Both sides on a white paper page, scaled so the longest page side is at most [maxLongSide]. */
    private fun composeCard(front: Mat, back: Mat?, maxLongSide: Int): Mat {
        val layout = cardPageLayout(paperSizeForRegion(country()))
        val f = min(1.0, maxLongSide.toDouble() / max(layout.pageWidth, layout.pageHeight))
        val canvas = Mat(max(1, (layout.pageHeight * f).roundToInt()), max(1, (layout.pageWidth * f).roundToInt()), CvType.CV_8UC3, Scalar(255.0, 255.0, 255.0))
        try {
            place(canvas, front, layout.front, f)
            if (back != null) place(canvas, back, layout.back, f)
            return canvas
        } catch (e: Throwable) {
            canvas.release(); throw e
        }
    }

    // Scaled to fit the box, keeping its proportions, and centred in it.
    private fun place(canvas: Mat, side: Mat, box: PxBox, f: Double) {
        val bw = box.width * f; val bh = box.height * f
        val s = min(bw / side.cols(), bh / side.rows())
        val w = min(canvas.cols(), max(1, (side.cols() * s).roundToInt()))
        val h = min(canvas.rows(), max(1, (side.rows() * s).roundToInt()))
        val x = ((box.x * f + (bw - w) / 2).roundToInt()).coerceIn(0, canvas.cols() - w)
        val y = ((box.y * f + (bh - h) / 2).roundToInt()).coerceIn(0, canvas.rows() - h)
        val resized = Mat()
        val target = canvas.submat(Rect(x, y, w, h))
        try {
            Imgproc.resize(side, resized, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, if (s < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
            resized.copyTo(target)
        } finally {
            resized.release(); target.release()
        }
    }

    private fun scaleDown(mat: Mat, maxLongSide: Int): Mat {
        val long = max(mat.cols(), mat.rows())
        if (long <= maxLongSide) return mat.clone()
        val s = maxLongSide.toDouble() / long
        return Mat().also {
            Imgproc.resize(mat, it, Size(max(1.0, (mat.cols() * s).roundToInt().toDouble()), max(1.0, (mat.rows() * s).roundToInt().toDouble())), 0.0, 0.0, Imgproc.INTER_AREA)
        }
    }

    private fun toBitmap(bgr: Mat): Bitmap {
        val rgba = Mat()
        try {
            Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_BGR2RGBA)
            val bitmap = createBitmap(rgba.cols(), rgba.rows())
            try { Utils.matToBitmap(rgba, bitmap) } catch (e: Throwable) { bitmap.recycle(); throw e }
            return bitmap
        } finally {
            rgba.release()
        }
    }

    // A failed cache write only costs speed next time, so it never fails the render.
    private suspend fun writeCache(file: File, pageId: String, key: String, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        var tmp: File? = null
        try {
            dir.mkdirs()
            tmp = File.createTempFile("tmp-", ".tmp", dir)
            FileOutputStream(tmp).use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw IOException("JPEG compress failed") }
            if (!tmp.renameTo(file)) throw IOException("rename failed")
            // Edits make the old files useless: remove this page's files made with any other key.
            dir.listFiles()?.forEach {
                val m = CACHE_NAME.matchEntire(it.name)
                if (m != null && m.groupValues[1] == pageId && m.groupValues[2] != key) it.delete()
            }
        } catch (_: IOException) {
        } finally {
            tmp?.delete() // no-op after a successful rename
        }
    }

    private companion object {
        const val EXPORT_DPI = 200
        const val EXPORT_MAX_LONG_SIDE = 3000
        const val EXPORT_QUALITY = 85
        const val IMAGE_MAX_LONG_SIDE = 4000
        const val IMAGE_QUALITY = 92
        val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")
        val CACHE_NAME = Regex("(.+)-([0-9a-f]{12})-\\d+-[A-Z_]+\\.jpg")
    }
}
