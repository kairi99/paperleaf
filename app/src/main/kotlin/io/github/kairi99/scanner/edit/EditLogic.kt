// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.signature.rotatedBoxClockwise
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.PlacedSignature
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import kotlin.math.max

/** The next turn, 90 degrees clockwise: 0, 90, 180, 270, 0. */
fun rotatedClockwise(degrees: Int) = ((degrees % 360) + 360 + 90) % 360

/** An ID card page keeps its paper layout when a side turns, so only other pages turn their signature boxes. */
fun rotatedSignatures(page: StoredPage): List<PlacedSignature> =
    if (page.idCard) page.signatures else page.signatures.map { it.copy(box = rotatedBoxClockwise(it.box)) }

/** "Page N of M" numbers for the page at [index] (0-based), never past the last page. */
fun editTitleNumbers(index: Int, count: Int): Pair<Int, Int> = (index.coerceIn(0, max(count - 1, 0)) + 1) to count

/** "Apply to all pages" only makes sense when there is another page. */
fun offerApplyToAll(pageCount: Int) = pageCount > 1

/** An ID card with a back asks Front or Back before a tool acts. */
fun needsSideChoice(page: StoredPage) = page.idCard && page.back != null

/**
 * Every change Edit saves, as blocking calls (run them off the main thread). Each goes through
 * [DocumentStore.updatePage] or [DocumentStore.updatePages], so a failure changes nothing.
 */
class EditActions(private val store: DocumentStore, private val docId: String) {
    fun load(): StoredDocument = store.get(docId)

    fun setFilter(pageId: String, filter: PageFilter): StoredDocument = store.updatePage(docId, pageId) { it.copy(filter = filter) }

    fun applyFilterToAll(filter: PageFilter): StoredDocument = store.updatePages(docId) { it.copy(filter = filter) }

    /** Replaces the page's placed signatures. */
    fun setSignatures(pageId: String, signatures: List<PlacedSignature>): StoredDocument =
        store.updatePage(docId, pageId) { it.copy(signatures = signatures) }

    /** Turns one side 90 degrees clockwise. BACK on a page with no back changes nothing. */
    fun rotate(pageId: String, side: CardSide): StoredDocument = store.updatePage(docId, pageId) { page ->
        if (side == CardSide.BACK) page.back?.let { page.copy(back = it.copy(rotation = rotatedClockwise(it.rotation))) } ?: page
        else page.copy(rotation = rotatedClockwise(page.rotation), signatures = rotatedSignatures(page)) // the boxes turn with the page
    }
}
