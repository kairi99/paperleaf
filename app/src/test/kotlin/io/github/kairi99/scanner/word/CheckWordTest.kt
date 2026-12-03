// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import androidx.lifecycle.ViewModelStore
import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.storage.StoredArea
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.StoredWordAreas
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class CheckWordTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined) // runs each step at once
    private val plain = StoredPage("a", "a.jpg", null)
    private fun fresh(p: StoredPage, vararg areas: StoredArea) = p.copy(wordAreas = StoredWordAreas(editKey(p), areas.toList()))
    private val text = StoredArea(listOf(0.1, 0.1, 0.9, 0.3), "TEXT", true)
    private val table = StoredArea(listOf(0.1, 0.5, 0.9, 0.8), "TABLE", false)

    private class Calls {
        val saved = mutableListOf<Triple<String, Int, Boolean>>()
        val areas = mutableListOf<Pair<String, StoredWordAreas>>()
        var ocr = 0
        var detect = 0
    }

    private fun vm(
        pages: List<StoredPage>, c: Calls = Calls(),
        recognise: suspend (StoredPage) -> PageText = { PageText(listOf(OcrWord("hi", listOf(0.1, 0.1, 0.2, 0.2))), "hi") },
        detect: suspend (StoredPage) -> List<Detected> = { listOf(Detected(AreaKind.TEXT, 0.9, listOf(0.0, 0.0, 1.0, 0.5))) },
    ) = CheckWordViewModel(
        { pages }, { c.ocr++; recognise(it) }, { c.detect++; detect(it) },
        { id, a -> c.areas += id to a }, { id, i, t -> c.saved += Triple(id, i, t) }, scope = scope,
    ).also { it.start() }

    private fun ready(vm: CheckWordViewModel) = vm.states[vm.index] as WordPageState.Ready

    @Test fun toggleSavesChoice() {
        val c = Calls()
        val vm = vm(listOf(fresh(plain, text)), c)
        vm.tap(0)
        assertThat(c.saved).containsExactly(Triple("a", 0, false))
        assertThat(ready(vm).areas[0].asText).isFalse()
        vm.tap(0)
        assertThat(c.saved.last()).isEqualTo(Triple("a", 0, true))
        assertThat(ready(vm).areas[0].asText).isTrue()
    }

    @Test fun tableToggleShowsNote() {
        val c = Calls()
        val vm = vm(listOf(fresh(plain, text, table)), c)
        assertThat(vm.tableNote).isFalse()
        vm.tap(1)
        assertThat(vm.tableNote).isTrue()
        assertThat(c.saved).isEmpty()
        assertThat(ready(vm).areas[1].asText).isFalse()
        vm.tap(0) // another area clears the note
        assertThat(vm.tableNote).isFalse()
    }

    @Test fun createWorksWithoutVisitingPages() {
        val gate = CompletableDeferred<List<Detected>>()
        val pages = listOf("a", "b", "c").map { StoredPage(it, "$it.jpg", null) }
        val vm = vm(pages, detect = { gate.await() })
        assertThat(vm.states[0]).isEqualTo(WordPageState.Detecting)
        assertThat(vm.states[2]).isEqualTo(WordPageState.Waiting) // never visited
        assertThat(vm.canCreate).isTrue()
    }

    @Test fun leavingCancelsDetection() {
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val store = ViewModelStore()
        val vm = CheckWordViewModel(
            { listOf(plain) }, { PageText(emptyList(), "") },
            { started.complete(Unit); try { CompletableDeferred<List<Detected>>().await() } catch (e: kotlinx.coroutines.CancellationException) { cancelled = true; throw e } },
            { _, _ -> }, { _, _, _ -> }, scope = scope,
        )
        store.put("k", vm)
        vm.start()
        assertThat(started.isCompleted).isTrue()
        assertThat(cancelled).isFalse()
        store.clear() // the nav entry is gone
        assertThat(cancelled).isTrue()
    }

    @Test fun freshAreasSkipDetection() {
        val c = Calls()
        val vm = vm(listOf(fresh(plain, text, table)), c)
        assertThat(c.detect).isEqualTo(0)
        assertThat(c.ocr).isEqualTo(0)
        assertThat(c.areas).isEmpty()
        assertThat(ready(vm).areas.map { it.kind }).containsExactly(AreaKind.TEXT, AreaKind.TABLE)
    }

    @Test fun staleAreasRedetect() {
        val c = Calls()
        val stale = plain.copy(wordAreas = StoredWordAreas("old-key", listOf(text)))
        val vm = vm(listOf(stale), c)
        assertThat(c.detect).isEqualTo(1)
        assertThat(c.areas.single().second.geometryKey).isEqualTo(editKey(stale))
        assertThat(ready(vm).areas.single().kind).isEqualTo(AreaKind.TEXT)
    }

    @Test fun emptyPageNoticeShown() {
        val vm = vm(listOf(plain), recognise = { PageText(emptyList(), "") }, detect = { emptyList() })
        val r = ready(vm)
        assertThat(r.flags).containsExactly(AreaFlag.EMPTY_PAGE)
        assertThat(r.areas.single().kind).isEqualTo(AreaKind.PICTURE)
    }

    @Test fun failedDetectionShowsLayoutNotice() {
        val vm = vm(listOf(plain), detect = { error("model") })
        assertThat(ready(vm).flags).containsExactly(AreaFlag.LAYOUT_FAILED)
    }

    @Test fun nextPageIsReadyAheadAndNavigationClamps() {
        val pages = listOf("a", "b", "c").map { StoredPage(it, "$it.jpg", null) }
        val vm = vm(pages)
        assertThat(vm.states.map { it::class.simpleName }).containsExactly("Ready", "Ready", "Waiting")
        vm.goTo(5)
        assertThat(vm.index).isEqualTo(2)
        vm.goTo(-1)
        assertThat(vm.index).isEqualTo(0)
    }

    @Test fun touchRegionsGrowSmallAreasWithoutOverlap() {
        val lone = touchRegions(listOf(Rect4(100f, 100f, 110f, 110f)), 48f).single()
        assertThat(lone.right - lone.left).isEqualTo(48f)
        assertThat(lone.bottom - lone.top).isEqualTo(48f)
        val two = touchRegions(listOf(Rect4(100f, 100f, 110f, 110f), Rect4(120f, 100f, 130f, 110f)), 48f)
        assertThat(two[0].right).isLessThanOrEqualTo(two[1].left)
        for ((i, b) in listOf(Rect4(100f, 100f, 110f, 110f), Rect4(120f, 100f, 130f, 110f)).withIndex()) {
            assertThat(two[i].left).isLessThanOrEqualTo(b.left); assertThat(two[i].right).isGreaterThanOrEqualTo(b.right)
            assertThat(two[i].top).isLessThanOrEqualTo(b.top); assertThat(two[i].bottom).isGreaterThanOrEqualTo(b.bottom)
        }
    }

    @Test fun chipInsideWhenAreaTouchesEdge() {
        val above = chipOffset(50f, 100f, 60f, 21f, 400f, 3f, 2f)
        assertThat(above).isEqualTo(-2f to -24f) // the mockup's place
        val whole = chipOffset(0f, 0f, 60f, 21f, 400f, 3f, 2f)
        assertThat(whole.second).isGreaterThanOrEqualTo(0f) // inside, on the page
        assertThat(whole.first).isGreaterThanOrEqualTo(0f)
        val wide = chipOffset(380f, 100f, 60f, 21f, 400f, 3f, 2f)
        assertThat(380f + wide.first + 60f).isLessThanOrEqualTo(400f)
    }
}
