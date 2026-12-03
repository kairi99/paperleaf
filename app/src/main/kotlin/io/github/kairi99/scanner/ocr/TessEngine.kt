// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ocr

import android.content.res.AssetManager
import com.googlecode.tesseract.android.TessBaseAPI
import io.github.kairi99.scanner.imaging.render.cardPageLayout
import io.github.kairi99.scanner.imaging.render.cardSideRegion
import io.github.kairi99.scanner.imaging.render.paperSizeForRegion
import io.github.kairi99.scanner.render.PageRenderer
import io.github.kairi99.scanner.storage.StoredPage
import org.opencv.core.Mat
import java.io.File

/** The bundled files (app/src/main/assets/tessdata) and their exact sizes. Update both together. */
val TESSDATA_SIZES = mapOf("eng.traineddata" to 4113088L, "spa.traineddata" to 2294433L)

fun installBundledTessdata(assets: AssetManager, noBackupFilesDir: File): File {
    installTessdata({ assets.open("tessdata/$it") }, File(noBackupFilesDir, "tessdata"), TESSDATA_SIZES)
    return noBackupFilesDir // Tesseract wants the folder that CONTAINS tessdata/
}

/** A greyscale Mat for Tesseract. Closing releases it. */
class MatOcrImage(val mat: Mat, override val region: List<Double>) : OcrImage {
    override fun close() { mat.release() }
}

/** Tesseract 4.9 with the default page and engine modes measured in early tests. Only the OcrService's lock uses it, one job at a time. */
class TessEngine(dataRoot: File, langs: String) : OcrEngine {
    private val api = TessBaseAPI()

    init {
        if (!api.init(dataRoot.path, langs)) { api.recycle(); throw IllegalStateException("Tesseract could not start") }
    }

    override fun recognise(image: OcrImage): RawOcr {
        val mat = (image as MatOcrImage).mat
        val w = mat.cols(); val h = mat.rows()
        val bytes = ByteArray(w * h)
        val grey = if (mat.isContinuous) mat else mat.clone()
        try { grey.get(0, 0, bytes) } finally { if (grey !== mat) grey.release() }
        api.setImage(bytes, w, h, 1, w)
        val text = api.utF8Text.orEmpty()
        val words = mutableListOf<RawWord>()
        val it = api.resultIterator
        if (it != null) {
            try {
                it.begin()
                do {
                    val t = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                    val r = it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    if (!t.isNullOrEmpty() && r != null) {
                        words += RawWord(t, listOf(r.left.toDouble() / w, r.top.toDouble() / h, r.right.toDouble() / w, r.bottom.toDouble() / h).map { v -> v.coerceIn(0.0, 1.0) }, it.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                    }
                } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            } finally {
                it.delete()
            }
        }
        return RawOcr(text, words)
    }

    override fun stop() = api.stop()
    override fun close() = api.recycle()
}

/**
 * Greyscale OCR images from [renderer]. For an ID card each side is its own image, and its region is where the renderer
 * puts that side on the composed paper page, so boxes line up with the page used for PDF export.
 */
class PageOcrImages(private val renderer: PageRenderer, private val country: () -> String) : OcrImages {
    override suspend fun load(docId: String, page: StoredPage, side: Int): OcrImage {
        val mat = renderer.ocrInput(docId, page, side)
        val region = if (!page.idCard) listOf(0.0, 0.0, 1.0, 1.0) else {
            val layout = cardPageLayout(paperSizeForRegion(country()))
            cardSideRegion(layout, if (side == 0) layout.front else layout.back, mat.cols(), mat.rows())
        }
        return MatOcrImage(mat, region)
    }
}
