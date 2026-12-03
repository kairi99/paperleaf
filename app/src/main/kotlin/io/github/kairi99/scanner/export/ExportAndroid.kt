// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.imaging.render.paperSizeForRegion
import io.github.kairi99.scanner.ocr.OcrService
import io.github.kairi99.scanner.render.drawSignatureGeometry
import io.github.kairi99.scanner.signature.StoredSignature
import io.github.kairi99.scanner.signature.resolveSignatures
import io.github.kairi99.scanner.signature.signatureGeometry
import io.github.kairi99.scanner.word.DocxBlock
import io.github.kairi99.scanner.word.DocxSignature
import io.github.kairi99.scanner.word.PageImage
import io.github.kairi99.scanner.word.WordPageBuilder
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import io.github.kairi99.scanner.render.PageRenderer
import io.github.kairi99.scanner.storage.StoredPage
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** [ExportSource] on the app's renderer and text reader for one scan. [word] makes the pages of a Word file. */
class RendererExportSource(
    private val renderer: PageRenderer, private val ocr: OcrService, private val docId: String, private val country: () -> String,
    private val word: WordPageBuilder, private val typeface: () -> Typeface,
) : ExportSource {
    override suspend fun image(page: StoredPage, watermark: WatermarkSpec?) = renderer.exportJpeg(docId, page, watermark, asImage = true)
    override fun pdfPage(page: StoredPage, watermark: WatermarkSpec?) = pdfPageInput(renderer, ocr, docId, page, country(), watermark)
    override suspend fun wordPage(page: StoredPage) = word.build(page)
    override fun watermarkPng(spec: WatermarkSpec) = watermarkPng(spec, typeface())
}

private const val WORD_LONG_SIDE = 2339 // 200 dpi on the long side of A4, under the 3000 cap
private const val WORD_JPEG_QUALITY = 85
private const val WATERMARK_DPI = 150

/** The straightened page before any filter, rendered once at about 200 dpi; pictures are cropped from it in memory. */
suspend fun renderWordImage(renderer: PageRenderer, docId: String, page: StoredPage, country: String): PageImage {
    val bmp = renderer.preview(docId, page, WORD_LONG_SIDE, PageFilter.ORIGINAL, withSignatures = false) // signatures are separate pictures
    val hint = if (page.idCard) paperSizeForRegion(country) else null
    val (wPt, hPt) = pageSizeFor(bmp.width, bmp.height, hint)
    return object : PageImage {
        override val widthMm = wPt / 72.0 * 25.4
        override val heightMm = hPt / 72.0 * 25.4
        override fun crop(box: List<Double>): DocxBlock.Picture {
            val x0 = (box[0] * bmp.width).roundToInt().coerceIn(0, bmp.width - 1)
            val y0 = (box[1] * bmp.height).roundToInt().coerceIn(0, bmp.height - 1)
            val x1 = (box[2] * bmp.width).roundToInt().coerceIn(x0 + 1, bmp.width)
            val y1 = (box[3] * bmp.height).roundToInt().coerceIn(y0 + 1, bmp.height)
            val part = Bitmap.createBitmap(bmp, x0, y0, x1 - x0, y1 - y0)
            try {
                val out = ByteArrayOutputStream()
                if (!part.compress(Bitmap.CompressFormat.JPEG, WORD_JPEG_QUALITY, out)) throw IOException("JPEG compress failed")
                return DocxBlock.Picture(out.toByteArray(), part.width, part.height, 0.0)
            } finally {
                if (part !== bmp) part.recycle()
            }
        }
        override fun release() = bmp.recycle()
    }
}

private const val SIGNATURE_DPI = 200
private const val SIGNATURE_MAX_SIDE = 1600

/** Each placed signature (saved ones only, valid boxes only) alone on a transparent PNG sized for its box on a [wMm] x [hMm] page. */
fun signaturePngs(page: StoredPage, saved: List<StoredSignature>, wMm: Double, hMm: Double): List<DocxSignature> =
    resolveSignatures(page, saved).map { (placed, s) ->
        val b = placed.box
        var w = (b[2] - b[0]) * wMm / 25.4 * SIGNATURE_DPI; var h = (b[3] - b[1]) * hMm / 25.4 * SIGNATURE_DPI
        val k = minOf(1.0, SIGNATURE_MAX_SIDE / maxOf(w, h)); w *= k; h *= k
        val bmp = createBitmap(maxOf(1, w.roundToInt()), maxOf(1, h.roundToInt()))
        try {
            // inset by half the stroke so round caps at the box edge stay inside the bitmap
            val pad = signatureGeometry(listOf(0.0, 0.0, 1.0, 1.0), s, bmp.width, bmp.height).widthPx / 2.0
            val inner = listOf(pad / bmp.width, pad / bmp.height, 1 - pad / bmp.width, 1 - pad / bmp.height)
            drawSignatureGeometry(Canvas(bmp), signatureGeometry(inner, s, bmp.width, bmp.height))
            val out = ByteArrayOutputStream()
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("PNG compress failed")
            DocxSignature(out.toByteArray(), b)
        } finally {
            bmp.recycle()
        }
    }

/** The watermark alone on a transparent A4 page at 150 dpi (outline included), as a PNG for the Word file's header. */
fun watermarkPng(spec: WatermarkSpec, typeface: Typeface): ByteArray {
    val w = (210 / 25.4 * WATERMARK_DPI).roundToInt(); val h = (297 / 25.4 * WATERMARK_DPI).roundToInt()
    val bmp = createBitmap(w, h) // starts fully transparent
    try {
        drawWatermark(Canvas(bmp), w, h, spec, typeface)
        val out = ByteArrayOutputStream()
        if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("PNG compress failed")
        return out.toByteArray()
    } finally {
        bmp.recycle()
    }
}

/** [Documents] on ContentResolver and DocumentsContract. */
class ResolverDocuments(private val resolver: ContentResolver) : Documents {
    override fun open(uri: String): OutputStream =
        resolver.openOutputStream(uri.toUri(), "wt") ?: throw IOException("Could not open the file")

    override fun delete(uri: String): Boolean = try { DocumentsContract.deleteDocument(resolver, uri.toUri()) } catch (_: Exception) { false }

    override fun listNames(tree: String): Set<String> {
        val t = tree.toUri()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))
        val names = HashSet<String>()
        // A null cursor means the folder can't be read (deleted outside the app): a failure, never "no files".
        val cursor = resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("Could not read the folder")
        cursor.use { c -> while (c.moveToNext()) c.getString(0)?.let(names::add) }
        return names
    }

    override fun create(tree: String, name: String, mime: String): String {
        val t = tree.toUri()
        val parent = DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))
        return DocumentsContract.createDocument(resolver, parent, mime, name)?.toString() ?: throw IOException("Could not create $name")
    }
}

/** The provider's authority; it matches the manifest's `${applicationId}.exports`. */
fun exportAuthority(context: Context) = context.packageName + ".exports"

/**
 * Android's share menu for [files] (all in the session folders under cacheDir/exports/): ACTION_SEND for one, ACTION_SEND_MULTIPLE
 * for several, FileProvider uris with read permission, in a chooser. The app that is chosen gets temporary access to these files only.
 */
fun shareIntent(context: Context, files: List<File>, mime: String): Intent {
    val uris = files.map { FileProvider.getUriForFile(context, exportAuthority(context), it) }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intent.type = mime
    intent.clipData = ClipData.newRawUri(null, uris[0]).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return Intent.createChooser(intent, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
