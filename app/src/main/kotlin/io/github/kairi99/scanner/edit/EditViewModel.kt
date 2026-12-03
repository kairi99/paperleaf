// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.StorageException
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface EditState {
    data object Loading : EditState
    data class Ready(val doc: StoredDocument) : EditState

    /** Missing, damaged or empty. The screen says so and offers Back. */
    data object Unavailable : EditState
}

enum class EditMessage { StorageFull, SaveFailed }

/**
 * The Edit page's state, scoped to its navigation entry. Files are read and written on [Dispatchers.IO] only. The
 * document is reloaded on every resume, because other screens change pages.
 *
 * **Saving.** Every change runs in [NonCancellable] on IO (leaving the screen can't stop a started save), one at a
 * time in the order asked. The shown pages change only after the store has saved: on failure a message is shown and the
 * saved document is loaded again, so the screen never shows a change that did not happen.
 */
class EditViewModel(private val app: PaperleafApp, private val docId: String, initialPageId: String?) : ViewModel() {
    private val actions = EditActions(app.store, docId)
    private val lock = Mutex()
    private var currentId: String? = initialPageId

    var state by mutableStateOf<EditState>(EditState.Loading); private set
    var current by mutableIntStateOf(0); private set
    var message by mutableStateOf<EditMessage?>(null); private set

    /** The filter that "Apply to all pages" would save, or null when it is not offered. */
    var applyAllOffer by mutableStateOf<PageFilter?>(null); private set

    val pages: List<StoredPage> get() = (state as? EditState.Ready)?.doc?.pages.orEmpty()

    /** Loads the saved document (call on every resume). */
    fun reload() {
        viewModelScope.launch {
            val loaded = lock.withLock { withContext(Dispatchers.IO) { loadState() } }
            show(loaded)
        }
    }

    private fun loadState(): EditState = try {
        actions.load().let { if (it.pages.isEmpty()) EditState.Unavailable else EditState.Ready(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EditState.Unavailable
    }

    private fun show(new: EditState) {
        if (new is EditState.Ready) {
            val ids = new.doc.pages.map { it.id }
            current = ids.indexOf(currentId).takeIf { it >= 0 } ?: current.coerceIn(0, ids.lastIndex)
            currentId = ids[current]
        }
        state = new
    }

    /** The pager settled on [index]. */
    fun onPageShown(index: Int) {
        val ids = pages.map { it.id }
        if (index !in ids.indices || index == current) return
        current = index; currentId = ids[index]
        applyAllOffer = null
    }

    fun dismissOffer() { applyAllOffer = null }
    fun dismissMessage() { message = null }

    fun setFilter(pageId: String, filter: PageFilter) {
        if (pages.firstOrNull { it.id == pageId }?.filter == filter) return
        save(offer = filter) { it.setFilter(pageId, filter) }
    }

    fun applyFilterToAll(filter: PageFilter) = save { it.applyFilterToAll(filter) }

    fun rotate(pageId: String, side: CardSide) = save { it.rotate(pageId, side) }

    private fun save(offer: PageFilter? = null, change: (EditActions) -> StoredDocument) {
        message = null; applyAllOffer = null // any other action hides the offer and the old message
        viewModelScope.launch {
            val result = withContext(NonCancellable + Dispatchers.IO) {
                lock.withLock { try { Result.success(change(actions)) } catch (e: Exception) { Result.failure(e) } }
            }
            result.onSuccess {
                show(EditState.Ready(it))
                if (offer != null && offerApplyToAll(it.pages.size)) applyAllOffer = offer
            }.onFailure {
                message = if (it is StorageException.NoSpace) EditMessage.StorageFull else EditMessage.SaveFailed
                reload() // pages that did save before the failure are shown as they are
            }
        }
    }

    /** The page as shown, or throws [io.github.kairi99.scanner.render.PageUnavailableException]. */
    suspend fun preview(page: StoredPage, maxLongSide: Int, filter: PageFilter = page.filter): Bitmap =
        app.renderer.preview(docId, page, maxLongSide, filter)
}
