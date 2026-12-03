// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.edit.EditActions
import io.github.kairi99.scanner.storage.PlacedSignature
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Place signature for one page. The placement is a draft: only Done saves it (in [NonCancellable]), Back leaves the page as it was.
 * The page is shown without its signatures; the screen draws the draft boxes on top, so dragging never re-renders the page.
 */
class SignPlaceViewModel(private val app: PaperleafApp, private val docId: String, private val pageId: String) : ViewModel() {
    var page by mutableStateOf<StoredPage?>(null); private set
    var saved by mutableStateOf<List<StoredSignature>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var placed by mutableStateOf<List<PlacedSignature>>(emptyList()); private set
    var selected by mutableStateOf<String?>(null); private set
    var finished by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    private var pageAspect = 0.0
    private var autoPlaced = false

    /** Loads the page and the saved signatures (call on every resume: the drawing screen may have added one). */
    fun reload() {
        viewModelScope.launch {
            val (p, sigs) = withContext(Dispatchers.IO) { try { app.store.get(docId).pages.firstOrNull { it.id == pageId } to app.signatures.list() } catch (e: CancellationException) { throw e } catch (_: Exception) { null to emptyList() } }
            if (page == null && p != null) {
                placed = p.signatures.filter { s -> sigs.any { it.id == s.sigId } && validBox(s.box) } // a missing signature is dropped on Done
                selected = placed.firstOrNull()?.sigId
            }
            page = p ?: page; saved = sigs; loaded = true
            if (!autoPlaced && placed.isEmpty() && sigs.isNotEmpty()) { autoPlaced = true; place(sigs.first().id) } // the mockup opens with one on the page
        }
    }

    /** The shown page without signatures. Also tells the view model the page's shape, which every box depends on. */
    suspend fun preview(maxLongSide: Int): Bitmap? {
        val p = page ?: return null
        return app.renderer.preview(docId, p, maxLongSide, p.filter, withSignatures = false).also { setPageAspect(it.width.toDouble() / it.height) }
    }

    private fun aspectOf(id: String) = saved.firstOrNull { it.id == id }?.aspect ?: 1.0

    private fun setPageAspect(a: Double) {
        if (a == pageAspect) return
        pageAspect = a
        placed = placed.map { it.copy(box = fittedBox(it.box, aspectOf(it.sigId), a)) } // a turn or a new crop can leave a box off-shape
    }

    /** Puts saved signature [id] on the page (or selects it if it is already there). */
    fun place(id: String) {
        val s = saved.firstOrNull { it.id == id } ?: return
        if (placed.none { it.sigId == id }) {
            val a = if (pageAspect > 0) pageAspect else 0.707
            placed = placed + PlacedSignature(id, defaultBox(s.aspect, a))
        }
        selected = id
    }

    private fun change(f: (List<Double>, Double, Double) -> List<Double>) {
        val id = selected ?: return
        if (pageAspect <= 0) return
        placed = placed.map { if (it.sigId == id) it.copy(box = f(it.box, aspectOf(id), pageAspect)) else it }
    }

    fun move(dx: Double, dy: Double) = change { b, _, _ -> movedBox(b, dx, dy) }
    fun size(factor: Double) = change { b, sa, pa -> sizedBox(b, factor, sa, pa) }
    fun dragCorner(corner: BoxCorner, x: Double, y: Double) = change { b, sa, pa -> cornerDraggedBox(b, corner, x, y, sa, pa) }

    fun deleteSelected() {
        val id = selected ?: return
        placed = placed.filter { it.sigId != id }
        selected = placed.firstOrNull()?.sigId
    }

    fun done() {
        val p = page ?: return
        val result = placed
        viewModelScope.launch {
            failed = false
            try {
                withContext(NonCancellable + Dispatchers.IO) { EditActions(app.store, docId).setSignatures(p.id, result) }
                finished = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
    }
}
