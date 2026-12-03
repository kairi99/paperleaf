// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.document

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import io.github.kairi99.scanner.edit.EditMessage
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.StorageException
import io.github.kairi99.scanner.storage.StoredDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

const val NAME_MAX = 100

/** Rename can be saved when the name is not blank. */
fun canSaveName(text: String) = text.isNotBlank()

/** At most [NAME_MAX] characters (whole code points, like the store). */
fun limitName(text: String) = if (text.codePointCount(0, text.length) <= NAME_MAX) text else text.substring(0, text.offsetByCodePoints(0, NAME_MAX))

/**
 * One scan's page. All store work goes to [scope], which must be the app's one-at-a-time store scope, so a started
 * rename or delete finishes even if the screen closes. The dialogs live here so they survive rotation.
 */
class DocumentViewModel(private val store: DocumentStore, private val docId: String, private val scope: CoroutineScope) : ViewModel() {
    var doc by mutableStateOf<StoredDocument?>(null); private set
    var message by mutableStateOf<EditMessage?>(null); private set
    var askRename by mutableStateOf(false); private set
    var askDelete by mutableStateOf(false); private set
    var deleted by mutableStateOf(false); private set

    /** Loads the saved scan (call on every resume). A scan that is gone counts as deleted. */
    fun reload() {
        scope.launch {
            try { doc = store.get(docId) } catch (e: CancellationException) { throw e }
            catch (e: StorageException.NotFound) { deleted = true } catch (e: Exception) { failed(e) }
        }
    }

    fun askRename() { askRename = true }
    fun dismissRename() { askRename = false }
    fun askDelete() { askDelete = true }
    fun dismissDelete() { askDelete = false }
    fun dismissMessage() { message = null }

    /** Saves the trimmed name. The dialog closes only when it worked. */
    fun rename(name: String) {
        if (!canSaveName(name)) return
        scope.launch {
            try { doc = store.rename(docId, name); askRename = false } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
        }
    }

    fun confirmDelete() {
        askDelete = false
        scope.launch {
            try { store.delete(docId); deleted = true } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
        }
    }

    private fun failed(e: Exception) { message = if (e is StorageException.NoSpace) EditMessage.StorageFull else EditMessage.SaveFailed }
}
