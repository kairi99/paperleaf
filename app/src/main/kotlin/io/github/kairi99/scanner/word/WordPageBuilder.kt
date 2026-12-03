// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.storage.StoredArea
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.StoredWordAreas
import io.github.kairi99.scanner.storage.freshWordAreas
import kotlinx.coroutines.CancellationException

/** One straightened, unfiltered page held in memory. [release] frees it; the builder calls it as soon as the page is done. */
interface PageImage {
    val widthMm: Double
    val heightMm: Double
    /** The picture in [box] (x0, y0, x1, y1, 0 to 1 of the page) as a JPEG, quality 85. [DocxBlock.Picture.relWidth] is set by the caller. */
    fun crop(box: List<Double>): DocxBlock.Picture
    fun release()
}

/**
 * One scan page as a [DocxPage]: the page's saved area choices when they are fresh (no layout run), otherwise OCR, layout and
 * [buildAreas], saved with [saveAreas] (the only thing written; a failed save is ignored and the areas are found again next time).
 * The page image is made once and released before the next page, so one page is alive at a time.
 */
class WordPageBuilder(
    private val recognise: suspend (StoredPage) -> PageText,
    private val detect: suspend (StoredPage) -> List<Detected>,
    private val saveAreas: suspend (StoredPage, StoredWordAreas) -> Unit,
    private val render: suspend (StoredPage) -> PageImage,
    private val sideBoxes: (StoredPage) -> List<List<Double>> = { emptyList() },
    /** The placed signatures as transparent pictures, for the page's size in mm. A missing signature is left out. */
    private val signatures: (StoredPage, Double, Double) -> List<DocxSignature> = { _, _, _ -> emptyList() },
) {
    suspend fun build(page: StoredPage): DocxPage {
        val fresh = page.freshWordAreas()
        val ocr: PageText
        val areas: PageAreas
        if (fresh != null) {
            ocr = if (fresh.areas.any { it.asText }) recognise(page) else PageText(emptyList(), "")
            areas = PageAreas(areasWithWords(fresh.areas, ocr), fresh.areaFlags())
        } else {
            ocr = recognise(page)
            val found = try { detect(page) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            areas = buildAreas(found, ocr, page.idCard, sideBoxes(page))
            try {
                saveAreas(page, StoredWordAreas(editKey(page), areas.areas.map { StoredArea(it.box, it.kind.name, it.asText) }, areas.flags.map { it.name }.toSet()))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        val img = render(page)
        try {
            return DocxPage(img.widthMm, img.heightMm, blocksFor(areas, ocr, img.widthMm, img::crop), signatures(page, img.widthMm, img.heightMm))
        } finally {
            img.release()
        }
    }
}
