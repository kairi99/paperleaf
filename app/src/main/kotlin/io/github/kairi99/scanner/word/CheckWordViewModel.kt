// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import io.github.kairi99.scanner.imaging.render.CardLayout
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.storage.StoredArea
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.StoredWordAreas
import io.github.kairi99.scanner.storage.freshWordAreas
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One area as this screen shows it. Words are not needed here; Create Word file reads them from the OCR cache. */
data class ShownArea(val box: List<Double>, val kind: AreaKind, val asText: Boolean)

sealed interface WordPageState {
    data object Waiting : WordPageState
    data object Detecting : WordPageState
    data class Ready(val areas: List<ShownArea>, val flags: Set<AreaFlag>) : WordPageState
    /** Reading the page failed; the file's creation will try again. */
    data object Failed : WordPageState
}

/** The two card boxes (x0 y0 x1 y1, 0 to 1 of the paper page) an ID card page's areas are. */
fun cardSideBoxes(l: CardLayout, hasBack: Boolean): List<List<Double>> =
    listOfNotNull(l.front, l.back.takeIf { hasBack }).map {
        listOf(it.x.toDouble() / l.pageWidth, it.y.toDouble() / l.pageHeight, (it.x + it.width).toDouble() / l.pageWidth, (it.y + it.height).toDouble() / l.pageHeight)
    }

/**
 * Check Word file for one scan. Shows a page at a time and finds the next page's areas ahead of time, one job at a time:
 * going to another page cancels the job, and [scope] (the entry's own, cancelled when it is cleared) ends it when the screen
 * is left. A page with fresh saved areas is shown as saved, without OCR or layout. [saveAreas] and [saveChoice] write at once
 * (the screen runs them on the store's scope, in order).
 */
class CheckWordViewModel(
    private val pagesOf: suspend () -> List<StoredPage>,
    private val recognise: suspend (StoredPage) -> PageText,
    private val detect: suspend (StoredPage) -> List<Detected>,
    private val saveAreas: (pageId: String, StoredWordAreas) -> Unit,
    private val saveChoice: (pageId: String, index: Int, asText: Boolean) -> Unit,
    private val sideBoxes: (StoredPage) -> List<List<Double>> = { emptyList() },
    private val scope: CoroutineScope,
) : ViewModel(scope) {
    private var pages: List<StoredPage> = emptyList()
    var states by mutableStateOf<List<WordPageState>>(emptyList()); private set
    var index by mutableIntStateOf(0); private set
    /** The area last tapped on this page, shown as selected. */
    var selected by mutableStateOf<Int?>(null); private set
    var tableNote by mutableStateOf(false); private set
    private var job: Job? = null
    private var started = false

    fun pageAt(i: Int) = pages.getOrNull(i)
    val total get() = states.size
    /** Create Word file never waits for pages to be visited; unvisited ones are checked when the file is made. */
    val canCreate get() = states.isNotEmpty()

    /** Loads the pages and starts on the first. Calling it again (rotation) changes nothing. */
    fun start() {
        if (started) return
        started = true
        job = scope.launch {
            pages = try { pagesOf() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            states = pages.map { WordPageState.Waiting }
            if (pages.isNotEmpty()) work(0)
        }
    }

    fun goTo(i: Int) {
        if (pages.isEmpty()) return
        val to = i.coerceIn(0, pages.lastIndex)
        if (to == index && states[to] !is WordPageState.Waiting) return
        index = to; selected = null; tableNote = false
        job?.cancel()
        job = scope.launch { work(to) }
    }

    /** Switches area [i] of the shown page between Text and Picture, or explains why a table can't. */
    fun tap(i: Int) {
        val s = states.getOrNull(index) as? WordPageState.Ready ?: return
        val a = s.areas.getOrNull(i) ?: return
        selected = i
        if (a.kind == AreaKind.TABLE) { tableNote = true; return }
        tableNote = false
        set(index, s.copy(areas = s.areas.mapIndexed { n, x -> if (n == i) x.copy(asText = !x.asText) else x }))
        saveChoice(pages[index].id, i, !a.asText)
    }

    private suspend fun work(i: Int) {
        ensure(i)
        if (i + 1 < pages.size) ensure(i + 1)
    }

    private fun set(i: Int, s: WordPageState) { states = states.toMutableList().also { it[i] = s } }

    private suspend fun ensure(i: Int) {
        if (states[i] is WordPageState.Ready) return
        val page = pages[i]
        set(i, WordPageState.Detecting)
        try {
            val fresh = page.freshWordAreas()
            if (fresh != null) {
                set(i, WordPageState.Ready(fresh.areas.map { ShownArea(it.box, it.areaKind(), it.asText) }, fresh.areaFlags()))
                return
            }
            val ocr = recognise(page)
            val found = try { detect(page) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val built = buildAreas(found, ocr, page.idCard, sideBoxes(page))
            saveAreas(page.id, StoredWordAreas(editKey(page), built.areas.map { StoredArea(it.box, it.kind.name, it.asText) }, built.flags.map { it.name }.toSet()))
            set(i, WordPageState.Ready(built.areas.map { ShownArea(it.box, it.kind, it.asText) }, built.flags))
        } catch (e: CancellationException) {
            if (states[i] == WordPageState.Detecting) set(i, WordPageState.Waiting) // stopped: ask again when shown
            throw e
        } catch (_: Exception) {
            set(i, WordPageState.Failed)
        }
    }
}
