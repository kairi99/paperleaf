// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.text

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What Copy text knows about one page. */
sealed interface PageResult {
    data object Waiting : PageResult
    /** Read; [text] may be empty (a page with no text). */
    data class Done(val text: String) : PageResult
    /** Reading failed, which is different from a page with no text. */
    data object Failed : PageResult
}

/**
 * Reads the pages of one scan in order, one at a time, showing each as soon as it is ready. [scope] is the view model's own
 * scope (the screen passes one that is cancelled when the entry is cleared), so leaving the screen cancels the job, and the
 * OCR service then stops Tesseract. [recognise] answers from the service's cache at once for pages it has read before.
 */
class CopyTextViewModel(
    private val pagesOf: suspend () -> List<StoredPage>,
    private val recognise: suspend (StoredPage) -> PageText,
    private val scope: CoroutineScope,
) : ViewModel(scope) {
    var results by mutableStateOf<List<PageResult>>(emptyList()); private set
    private var job: Job? = null
    private var langs: String? = null

    /** Starts (or, when [languages] changed, restarts) reading. The same languages again does nothing, so rotation keeps the work. */
    fun load(languages: String) {
        if (languages == langs) return
        langs = languages
        job?.cancel()
        job = scope.launch {
            val pages = try { pagesOf() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            results = pages.map { PageResult.Waiting }
            pages.forEachIndexed { i, page ->
                val r = try { PageResult.Done(recognise(page).text.trim()) } catch (e: CancellationException) { throw e } catch (_: Exception) { PageResult.Failed }
                results = results.toMutableList().also { it[i] = r }
            }
        }
    }

    val total get() = results.size
    /** The page being read, counted from 1 (shows "page N of M"). */
    val current get() = (results.indexOfFirst { it == PageResult.Waiting } + 1).coerceAtLeast(1)
    val finished get() = results.isNotEmpty() && results.none { it == PageResult.Waiting }
    private val texts get() = results.filterIsInstance<PageResult.Done>().map { it.text }.filter { it.isNotEmpty() }
    /** No page failed and none has text. */
    val noText get() = finished && texts.isEmpty() && results.none { it == PageResult.Failed }
    val canCopy get() = finished && texts.isNotEmpty()

    /** All pages' text in page order with a blank line between pages. Pages without text or that failed add nothing. */
    fun allText(): String = texts.joinToString("\n\n")
}
