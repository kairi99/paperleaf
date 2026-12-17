// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.importing

import android.content.ContentResolver
import android.net.Uri
import io.github.kairi99.scanner.capture.CapturePipeline
import io.github.kairi99.scanner.capture.CaptureResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ImportState {
    data object Idle : ImportState
    data class Running(val done: Int, val total: Int) : ImportState
    /** [openEdit] is true only when Home was on screen at the end, so a person who went elsewhere is not pulled away. */
    data class Finished(val result: ImportResult, val openEdit: Boolean) : ImportState
}

/** Runs imports on an app-level [scope], so leaving Home doesn't stop one. One import at a time. */
class ImportController(private val scope: CoroutineScope, private val resolver: ContentResolver, private val pipeline: CapturePipeline) {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state

    /** Set by Home while it is resumed. */
    val homeShown = AtomicBoolean(false)

    fun start(uris: List<Uri>) {
        if (uris.isEmpty() || !_state.compareAndSet(ImportState.Idle, ImportState.Running(0, uris.size))) return
        scope.launch {
            val result = try {
                importPhotos(
                    uris, { decodePickedPhoto(resolver, it) },
                    { docId, jpeg -> (pipeline.capture(docId, jpeg, 0) as? CaptureResult.Saved)?.let { SavedPage(it.document.id, it.page.id, it.corners == null) } },
                ) { d, t -> _state.value = ImportState.Running(d, t) }
            } catch (e: Exception) {
                ImportResult(null, 0, uris.size)
            }
            _state.value = ImportState.Finished(result, result.docId != null && homeShown.get())
        }
    }

    /** Home has shown the outcome. */
    fun consume() { if (_state.value is ImportState.Finished) _state.value = ImportState.Idle }
}
