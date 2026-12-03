// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.imaging.render.PaperSize
import io.github.kairi99.scanner.ocr.PageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.OutputStream
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext

/** A page image already filtered (and, later, watermarked) as JPEG bytes, with its pixel size. */
class PdfJpeg(val bytes: ByteArray, val widthPx: Int, val heightPx: Int)

/**
 * One scan page for the PDF. [jpeg] renders it (called once, when its turn comes; the bytes are dropped after being added).
 * [text] reads its words and may throw when OCR fails (an empty result is not a failure). [paperHint] is set for ID cards.
 */
class PdfPageInput(
    val paperHint: PaperSize?,
    val jpeg: suspend () -> PdfJpeg,
    val text: suspend () -> PageText,
)

sealed interface PdfResult {
    data class Written(val pageCount: Int) : PdfResult
    /** Nothing was written: OCR failed on these pages (1-based). Call again with allowMissingText = true to save without text. */
    data class OcrMissing(val pageNumbers: List<Int>) : PdfResult
}

/** One word of invisible text. Positions are in points, origin bottom-left, [y] is the baseline. [hScale] is a percentage. */
data class TextRun(val text: String, val x: Float, val y: Float, val fontSize: Float, val hScale: Float)

/** The PDF library behind [PdfWriter]. [textWidth] is the Helvetica width of [text] in 1/1000 em. */
interface PdfSink {
    fun textWidth(text: String): Float
    fun addPage(widthPt: Float, heightPt: Float, jpeg: ByteArray, runs: List<TextRun>)
    /** Locks the file with [userPassword] (AES, random owner password, printing and copying allowed). Called before [save]. */
    fun protect(userPassword: CharArray)
    fun save(out: OutputStream)
    fun close()
}

private const val PT_PER_MM = 72f / 25.4f
private const val ASPECT_TOLERANCE = 0.03

/** Page size in points (width, height). Hint first; else A4 or Letter when the aspect is within 3%; else 210 mm wide. */
fun pageSizeFor(widthPx: Int, heightPx: Int, paperHint: PaperSize?): Pair<Float, Float> {
    fun pt(p: PaperSize) = p.widthMm.toFloat() * PT_PER_MM to p.heightMm.toFloat() * PT_PER_MM
    if (paperHint != null) return pt(paperHint)
    val landscape = widthPx > heightPx
    val aspect = maxOf(widthPx, heightPx).toDouble() / minOf(widthPx, heightPx).coerceAtLeast(1)
    for (p in PaperSize.entries) {
        if (Math.abs(aspect / (p.heightMm / p.widthMm) - 1) <= ASPECT_TOLERANCE) {
            val (w, h) = pt(p)
            return if (landscape) h to w else w to h
        }
    }
    val w = 210f * PT_PER_MM
    return w to w * heightPx / widthPx.coerceAtLeast(1)
}

private val winAnsi = Charset.forName("windows-1252").newEncoder()

/** Each character WinAnsi can't hold (or control character) becomes '?'. Never throws. */
fun winAnsiSafe(text: String): String {
    val sb = StringBuilder()
    text.codePoints().forEach { cp ->
        val ok = cp in 0x20..0x7E || (cp in 0xA0..0xFFFF && winAnsi.canEncode(cp.toChar()))
        sb.append(if (ok) String(Character.toChars(cp)) else "?")
    }
    return sb.toString()
}

/**
 * Words as invisible-text runs. A word's 0-1 box (top-left origin) maps to points with y flipped; the baseline sits on the
 * box bottom, the font size is 0.9 of the box height, and the horizontal scale makes the string as wide as the box.
 * Words with an empty text or a broken box are skipped.
 */
fun textRuns(words: List<io.github.kairi99.scanner.ocr.OcrWord>, wPt: Float, hPt: Float, textWidth: (String) -> Float): List<TextRun> =
    words.mapNotNull { w ->
        val b = w.box
        if (b.size != 4 || b.any { !it.isFinite() }) return@mapNotNull null
        val x0 = b[0].coerceIn(0.0, 1.0); val x1 = b[2].coerceIn(0.0, 1.0)
        val y0 = b[1].coerceIn(0.0, 1.0); val y1 = b[3].coerceIn(0.0, 1.0)
        val text = winAnsiSafe(w.text.trim())
        val size = ((y1 - y0) * hPt * 0.9).toFloat()
        val natural = textWidth(text) / 1000f * size
        if (text.isEmpty() || size <= 0f || natural <= 0f || x1 <= x0) return@mapNotNull null
        TextRun(text, (x0 * wPt).toFloat(), ((1 - y1) * hPt).toFloat(), size, ((x1 - x0) * wPt / natural * 100).toFloat())
    }

/**
 * Writes a PDF page by page: render, add, release. With [searchable], OCR runs first for every page, one at a time;
 * if it fails on some pages and [allowMissingText] is false, nothing is written and [PdfResult.OcrMissing] says which.
 * Cancellation is checked between pages: the document is closed and [CancellationException] is thrown.
 */
class PdfWriter(private val searchable: Boolean = true, private val newSink: () -> PdfSink) {
    suspend fun write(
        pages: List<PdfPageInput>,
        out: OutputStream,
        onProgress: (Int) -> Unit,
        allowMissingText: Boolean = false,
        password: CharArray? = null,
    ): PdfResult {
        val texts = arrayOfNulls<PageText>(pages.size)
        if (searchable) {
            val missing = mutableListOf<Int>()
            pages.forEachIndexed { i, p ->
                coroutineContext.ensureActive()
                try { texts[i] = p.text() } catch (c: CancellationException) { throw c } catch (_: Exception) { missing += i + 1 }
            }
            if (missing.isNotEmpty() && !allowMissingText) return PdfResult.OcrMissing(missing)
        }
        val sink = newSink()
        try {
            pages.forEachIndexed { i, p ->
                coroutineContext.ensureActive()
                val img = p.jpeg()
                val (w, h) = pageSizeFor(img.widthPx, img.heightPx, p.paperHint)
                val runs = texts[i]?.let { textRuns(it.words, w, h, sink::textWidth) } ?: emptyList()
                sink.addPage(w, h, img.bytes, runs)
                onProgress(i + 1)
            }
            if (password != null) sink.protect(password)
            sink.save(out)
            return PdfResult.Written(pages.size)
        } finally {
            sink.close()
        }
    }
}
