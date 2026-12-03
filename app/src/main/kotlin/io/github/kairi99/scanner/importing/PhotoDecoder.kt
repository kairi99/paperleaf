// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.importing

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import io.github.kairi99.scanner.BuildConfig
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import io.github.kairi99.scanner.capture.exifOrientation
import java.io.ByteArrayOutputStream

/**
 * Turns a picked image into upright JPEG bytes (quality 92, no EXIF), or null when it can't be used. Blocking: call it off the
 * main thread. The size is read first and anything over 100 MP is refused before a pixel is decoded. Only one or two Bitmaps
 * exist at a time and all are recycled.
 */
fun decodePickedPhoto(resolver: ContentResolver, uri: Uri): ByteArray? =
    try {
        decode(resolver, uri).also { if (it == null) skipped("decode failed") }
    } catch (e: Exception) { skipped(e.javaClass.simpleName); throw e }
    catch (e: OutOfMemoryError) { skipped(e.javaClass.simpleName); throw e }

/** Debug builds only; never logs the URI or file name. */
private fun skipped(reason: String) { if (BuildConfig.DEBUG) Log.d("PaperleafImport", "Skipped an image: $reason") }

private fun decode(resolver: ContentResolver, uri: Uri): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    // With inJustDecodeBounds, decodeStream always returns null: only outWidth/outHeight say whether it worked.
    (resolver.openInputStream(uri) ?: run { skipped("no stream"); return null })
        .use { BitmapFactory.decodeStream(it, null, bounds) }
    val w = bounds.outWidth; val h = bounds.outHeight
    importBoundsProblem(w, h)?.let { skipped(it); return null }
    val tag = resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) } ?: 0
    val o = exifOrientation(tag)
    val opts = BitmapFactory.Options().apply { inSampleSize = importSampleSize(w, h); inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val src = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    try {
        val m = Matrix()
        val s = importRemainderScale(src.width, src.height)
        m.setScale(if (o.mirrored) -s else s, s) // the renderer mirrors first, then rotates
        m.postRotate(o.rotation.toFloat())
        val box = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()).also { m.mapRect(it) }
        m.postTranslate(-box.left, -box.top)
        val out = createBitmap(maxOf(1, Math.round(box.width())), maxOf(1, Math.round(box.height())))
        try {
            drawOnWhite(Canvas(out), { it.drawColor(Color.WHITE) }, { it.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG)) })
            val bytes = ByteArrayOutputStream()
            return if (out.compress(Bitmap.CompressFormat.JPEG, 92, bytes)) bytes.toByteArray() else null
        } finally { out.recycle() }
    } finally { src.recycle() }
}
