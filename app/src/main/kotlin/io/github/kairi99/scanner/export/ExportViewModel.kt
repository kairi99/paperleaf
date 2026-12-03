// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import io.github.kairi99.scanner.storage.StoredDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import java.io.File

/** "Exporting… page [page] of [total]" or "Recognising text… page [page] of [total]"; [file] of [files] (1-based) when there are several formats. */
data class ExportProgress(val phase: Phase, val page: Int, val total: Int, val file: Int = 1, val files: Int = 1)

/** Saved to the phone. [files] are the session files, which Share sends again as they are. */
class SavedExport(val files: List<ExportedFile>, val passwordProtected: Boolean = false)

/** A failure; [cleanupFailed]: an unfinished file could not be removed. */
data class ExportError(val cleanupFailed: Boolean)

/** What the app hands to Android's share menu. */
class ShareRequest(val files: List<File>, val mime: String)

/**
 * The Export sheet's state and actions. Save: the system picker is shown first ([needsFolder] says which one), then [onPicked]
 * builds the files and copies them. Share builds the files and hands them to [shareRequest]. Cancelling stops between pages and
 * leaves no message. The saved scan is only read.
 */
class ExportViewModel(
    private val runner: ExportRunner, private val loadDoc: suspend () -> StoredDocument, private val scope: CoroutineScope,
) : ViewModel() {
    var docName = ""; private set
    var pageCount by mutableIntStateOf(0); private set
    var name by mutableStateOf("")
    var formats by mutableStateOf(setOf(ExportFormat.PDF))
    var searchable by mutableStateOf(true)
    /** Off (null) for every new export. */
    var watermark by mutableStateOf<WatermarkSpec?>(null)

    /** The PDF password, in memory only (never saved, logged or put in a file name). Null is off; off again for every new export. */
    var password by mutableStateOf<CharArray?>(null); private set

    /** Sets the password when both entries are valid (see [passwordValid]); otherwise nothing changes and false is returned. */
    fun setPassword(entered: CharArray, confirm: CharArray): Boolean {
        if (!passwordValid(entered, confirm)) return false
        clearPassword(); password = entered.copyOf()
        return true
    }

    fun clearPassword() { password?.fill('\u0000'); password = null }

    var progress by mutableStateOf<ExportProgress?>(null); private set
    /** The number of pages without text, while the question "Save without searchable text?" is open. */
    var askMissing by mutableStateOf<Int?>(null); private set
    var saved by mutableStateOf<SavedExport?>(null); private set
    var error by mutableStateOf<ExportError?>(null); private set
    var shareRequest by mutableStateOf<ShareRequest?>(null); private set

    private var job: Job? = null
    private var saving = false // once saving starts, the runner owns the picked file's clean-up
    private var pending: Action? = null
    private var pickedFile: String? = null // the empty file the picker made; deleted if the build is cancelled or fails

    private sealed interface Action {
        class Save(val dest: String) : Action
        object Share : Action
    }

    /** Fills in the scan's name and page count. */
    fun load() {
        scope.launch {
            try {
                val d = loadDoc()
                docName = d.name; pageCount = d.pages.size
                if (name.isEmpty()) name = d.name
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = ExportError(false) }
        }
    }

    /** Turns a format on or off; the last one stays on. */
    fun toggle(f: ExportFormat) { formats = if (f !in formats) formats + f else if (formats.size > 1) formats - f else formats }

    /** The name for the single-file picker. */
    val fileName get() = safeFileName(name, formats.first().ext, docName)
    val needsFolder get() = formats.size > 1 || (ExportFormat.IMAGE in formats && pageCount > 1)
    /** The phase the progress line starts on: a searchable PDF reads its text first. */
    val startPhase get() = when (formats.min()) { ExportFormat.WORD -> Phase.WORD; ExportFormat.PDF -> if (searchable) Phase.RECOGNISING else Phase.EXPORTING; else -> Phase.EXPORTING }
    val busy get() = progress != null

    /** The picker's result; null means the person backed out: nothing happens. */
    fun onPicked(dest: String?) {
        if (dest == null || busy) return
        pickedFile = if (needsFolder) null else dest
        run(Action.Save(dest), false)
    }

    fun share() = run(Action.Share, false)

    /** Share the files just saved, exactly as they are. */
    fun shareSaved() {
        val s = saved ?: return
        shareRequest = ShareRequest(s.files.map { it.file }, shareMime(s.files))
    }

    fun shareHandled() { shareRequest = null }
    fun errorShown() { error = null }

    fun continueWithoutText() {
        val a = pending ?: return
        askMissing = null; pending = null
        run(a, true)
    }

    fun dismissAsk() { askMissing = null; pending = null; discardPicked(); clearPassword() }

    /** Stops between pages. The files are deleted and nothing is shown. */
    fun cancel() { job?.cancel(); job = null; progress = null; askMissing = null; pending = null; if (!saving) discardPicked(); clearPassword() }

    /** The sheet was closed: back to a fresh export (stops one that is running). */
    fun reset() {
        cancel()
        name = docName; formats = setOf(ExportFormat.PDF); searchable = true; watermark = null
        saved = null; error = null; shareRequest = null
    }

    private fun run(action: Action, allowMissing: Boolean) {
        if (busy) return
        saved = null; error = null
        val pw = if (ExportFormat.PDF in formats) password?.copyOf() else null // this export's own copy, wiped when it ends
        progress = ExportProgress(startPhase, 0, pageCount, 1, formats.size)
        // Lazy: `job` is set before the body runs, so Cancel inside the first step still finds it.
        val j = scope.launch(start = CoroutineStart.LAZY) {
            saving = false
            try {
                val doc = loadDoc()
                val req = ExportRequest(doc.id, name, formats, searchable && ExportFormat.PDF in formats, watermark, pw)
                when (val r = runner.build(req, doc.pages, doc.name, allowMissing) { progress = it }) {
                    is BuildResult.OcrMissing -> { askMissing = r.count; pending = action }
                    is BuildResult.Built -> finish(action, r.session, pw != null)
                }
            } catch (e: CancellationException) {
                if (saving) { if (runner.takeCleanupFailed()) error = ExportError(true) } else discardPicked()
                throw e
            } catch (e: Exception) {
                error = ExportError(false)
                if (!saving) discardPicked()
            } finally {
                pw?.fill('\u0000')
                if (askMissing == null) clearPassword() // kept only while "Save without searchable text?" is open
                progress = null
            }
        }
        job = j
        j.start()
    }

    private fun discardPicked() {
        val u = pickedFile ?: return
        pickedFile = null
        scope.launch { if (!runner.discard(u)) error = ExportError(true) }
    }

    private suspend fun finish(action: Action, session: ExportSession, locked: Boolean) {
        when (action) {
            Action.Share -> shareRequest = ShareRequest(session.files.map { it.file }, shareMime(session.files))
            is Action.Save -> {
                saving = true
                val r = if (needsFolder) runner.saveToTree(session, action.dest) else runner.saveToFile(session, action.dest)
                when (r) {
                    is SaveResult.Saved -> { saved = SavedExport(session.files.zip(r.names) { f, n -> ExportedFile(n, f.file, f.mime) }, locked); pickedFile = null }
                    is SaveResult.Failed -> { error = ExportError(r.cleanupFailed); pickedFile = null }
                }
            }
        }
    }

    override fun onCleared() { scope.cancel() }
}
