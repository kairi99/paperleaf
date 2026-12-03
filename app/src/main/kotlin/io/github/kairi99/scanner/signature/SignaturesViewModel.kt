// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import io.github.kairi99.scanner.storage.DocumentStore

/** The Signatures list. Store work runs on [scope], the app's one-at-a-time store scope, so a started delete finishes. */
class SignaturesViewModel(private val sigs: SignatureStore, private val docs: DocumentStore, private val scope: CoroutineScope) : ViewModel() {
    var list by mutableStateOf<List<StoredSignature>>(emptyList()); private set
    var failed by mutableStateOf(false); private set

    /** The number of pages to ask about ("Remove it from N pages?"), or null when no question is open. */
    var askRemoveFrom by mutableStateOf<Int?>(null); private set
    private var pending: String? = null

    fun reload() { scope.launch { list = sigs.list() } }

    /** Deletes at once if no page uses it; otherwise asks first. */
    fun requestDelete(id: String) {
        scope.launch {
            val n = try { pagesUsingSignature(docs, id) } catch (_: Exception) { failed = true; return@launch }
            if (n == 0) remove(id) else { pending = id; askRemoveFrom = n }
        }
    }

    fun confirmDelete() {
        val id = pending ?: return
        askRemoveFrom = null; pending = null
        scope.launch { remove(id) }
    }

    fun dismissDelete() { askRemoveFrom = null; pending = null }

    private fun remove(id: String) {
        failed = try { deleteSignature(sigs, docs, id); false } catch (_: Exception) { true }
        list = sigs.list()
    }
}

/** The drawing on the pad. Lives in a view model so turning the phone sideways keeps it. */
class SignaturePadViewModel(private val sigs: SignatureStore, private val scope: CoroutineScope) : ViewModel() {
    var strokes by mutableStateOf<List<SignatureStroke>>(emptyList()); private set
    /** The stroke being drawn; a snapshot list so each point is added without copying the rest. */
    val live = mutableStateListOf<Double>()

    /** Pad width / height, recorded from the pad when it is laid out. */
    var aspect by mutableStateOf(1.0)
    var ink by mutableStateOf(Ink.BLACK)
    var saved by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    val canSave get() = canSaveSignature(strokes, aspect)

    fun begin(x: Double, y: Double) { live.clear(); live.add(x); live.add(y) }
    fun extend(x: Double, y: Double) { live.add(x); live.add(y) }
    fun end() { if (live.isNotEmpty()) strokes = strokes + SignatureStroke(live.toList()); live.clear() }
    fun clear() { strokes = emptyList(); live.clear() }

    fun save() {
        if (!canSave) return
        val drawn = strokes; val color = ink; val shape = aspect
        scope.launch {
            try { sigs.save(color, shape, drawn); saved = true } catch (_: Exception) { failed = true }
        }
    }
}
