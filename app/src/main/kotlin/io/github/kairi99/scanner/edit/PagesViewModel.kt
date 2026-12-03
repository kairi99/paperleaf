// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import io.github.kairi99.scanner.storage.StorageException
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** How long "Page deleted" can be undone. */
const val UNDO_MS = 5000L

/** Runs [block] after [delayMs]; the returned function cancels it. Injected so tests need no real time. */
fun interface Scheduler {
    fun postDelayed(delayMs: Long, block: () -> Unit): () -> Unit
}

/** Move earlier is offered for every page but the first, and Move later for every page but the last. */
fun canMoveEarlier(pages: List<StoredPage>, index: Int) = index in 1..pages.lastIndex
fun canMoveLater(pages: List<StoredPage>, index: Int) = index in 0 until pages.lastIndex

/**
 * The Pages screen's state. All store work goes to [scope], which must be the app's (not this screen's) and must run
 * one job at a time in order, so a started save or delete is never cancelled and writes keep the order they were asked.
 *
 * **Reordering** changes the shown order at once and saves it with one `movePage`; the drag itself never calls here.
 * If the save fails the saved order is loaded again.
 *
 * **Delete** hides the page and keeps it as the one *pending* delete. Nothing is written until [commitPending], which
 * runs after [UNDO_MS], when another delete starts, and when the screen is left ([onCleared]). It takes the pending
 * page under [lock] before writing, so each delete is committed exactly once. [undo] just drops the pending delete.
 * The pending page stays in [all], so indices sent to the store still match the saved document.
 */
class PagesViewModel(
    private val store: DocumentStore, private val docId: String, private val scope: CoroutineScope, private val scheduler: Scheduler,
) : ViewModel() {
    private val lock = Any()
    private var all by mutableStateOf<List<StoredPage>>(emptyList())
    private var pending by mutableStateOf<StoredPage?>(null)
    private var cancelTimer: (() -> Unit)? = null
    private var version = 0 // bumped by every local change, so a slow reload can't undo one

    var loaded by mutableStateOf(false); private set
    var message by mutableStateOf<EditMessage?>(null); private set
    var askDeleteScan by mutableStateOf(false); private set
    var scanDeleted by mutableStateOf(false); private set

    /** The pages as shown: the saved ones without the one waiting to be deleted. */
    val pages: List<StoredPage> get() = all.filter { it.id != pending?.id }
    val canUndo: Boolean get() = pending != null

    /** Loads the saved pages (call on every resume). */
    fun reload() {
        val asked = synchronized(lock) { version }
        scope.launch {
            val doc = try { store.get(docId) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            synchronized(lock) {
                if (version == asked) { all = doc?.pages.orEmpty(); loaded = true }
            }
        }
    }

    /** Puts [pageId] at [toIndex] of the shown pages and saves it. */
    fun move(pageId: String, toIndex: Int) {
        synchronized(lock) {
            val shown = pages
            val from = shown.indexOfFirst { it.id == pageId }
            val to = toIndex.coerceIn(0, maxOf(shown.lastIndex, 0))
            if (from < 0 || from == to) return
            val page = shown[from]
            val target = all.indexOfFirst { it.id == shown[to].id } // the store still holds a pending page, so count it
            all = all.toMutableList().apply { remove(page); add(target, page) }
            message = null; version++
            scope.launch {
                try { store.movePage(docId, pageId, target) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e); reload() }
            }
        }
    }

    /** Deletes a page with Undo, or asks first when it is the last one. */
    fun delete(pageId: String) {
        synchronized(lock) {
            val shown = pages
            val page = shown.firstOrNull { it.id == pageId } ?: return
            if (shown.size == 1) { askDeleteScan = true; return }
            commitPending()
            message = null; version++
            pending = page
            cancelTimer = scheduler.postDelayed(UNDO_MS) { if (pending === page) commitPending() }
        }
    }

    fun undo() {
        synchronized(lock) { cancelTimer?.invoke(); cancelTimer = null; pending = null; version++ }
    }

    /** Writes the pending delete now, once. Safe to call when there is none. */
    fun commitPending() {
        synchronized(lock) {
            val page = pending ?: return
            cancelTimer?.invoke(); cancelTimer = null; pending = null
            val at = all.indexOfFirst { it.id == page.id }
            all = all - page; version++
            scope.launch {
                try { store.deletePage(docId, page.id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    synchronized(lock) { all = all.toMutableList().apply { add(at.coerceIn(0, size), page) }; version++; failed(e) }
                }
            }
        }
    }

    fun dismissDeleteScan() { askDeleteScan = false }

    /** The dialog's Delete: removes the whole document. */
    fun confirmDeleteScan() {
        synchronized(lock) {
            askDeleteScan = false
            commitPending()
            scope.launch {
                try { store.delete(docId); scanDeleted = true } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e); reload() }
            }
        }
    }

    fun dismissMessage() { message = null }

    private fun failed(e: Exception) { message = if (e is StorageException.NoSpace) EditMessage.StorageFull else EditMessage.SaveFailed }

    public override fun onCleared() = commitPending()
}
