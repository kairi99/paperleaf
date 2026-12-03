// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.FileOps
import io.github.kairi99.scanner.storage.RealFileOps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** A scheduler whose time only moves when a test says so. */
private class FakeScheduler : Scheduler {
    private class Task(val at: Long, val block: () -> Unit) { var cancelled = false }
    private val tasks = mutableListOf<Task>()
    private var now = 0L
    override fun postDelayed(delayMs: Long, block: () -> Unit): () -> Unit {
        val t = Task(now + delayMs, block); tasks += t
        return { t.cancelled = true }
    }
    fun advance(ms: Long) {
        now += ms
        tasks.filter { !it.cancelled && it.at <= now }.also { tasks.removeAll(it) }.forEach { it.block() }
    }
}

/** Counts the atomic renames, one per saved JSON. */
private class CountingFiles : FileOps by RealFileOps {
    val moves = AtomicLong()
    override fun move(from: File, to: File) { moves.incrementAndGet(); RealFileOps.move(from, to) }
}

class PagesViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ids = AtomicLong()
    private val time = AtomicLong(1_000)
    private val files = CountingFiles()
    private val store by lazy { DocumentStore(tmp.root, { time.incrementAndGet() }, files, newId = { UUID(0, ids.incrementAndGet()) }) }
    private val clock = FakeScheduler()
    private val photo: (File) -> Unit = { it.writeText("jpeg") }

    private fun doc(pages: Int): String {
        val d = store.create("Test")
        repeat(pages) { store.addPage(d.id, photo, null) }
        return d.id
    }

    // Unconfined runs the store work at once, so each call is finished when it returns.
    private fun vm(docId: String) = PagesViewModel(store, docId, CoroutineScope(Dispatchers.Unconfined), clock).also { it.reload() }
    private fun PagesViewModel.ids() = pages.map { it.id }
    private fun saved(docId: String) = store.get(docId).pages.map { it.id }

    @Test fun moveEarlierAndLater() {
        val id = doc(3); val (a, b, c) = saved(id); val vm = vm(id)
        vm.move(b, 0)
        assertThat(vm.ids()).containsExactly(b, a, c); assertThat(saved(id)).containsExactly(b, a, c)
        vm.move(b, 1)
        assertThat(saved(id)).containsExactly(a, b, c)
        vm.move(a, 2)
        assertThat(vm.ids()).containsExactly(b, c, a); assertThat(saved(id)).containsExactly(b, c, a)
    }

    @Test fun firstCannotMoveEarlier() {
        val id = doc(3); val vm = vm(id)
        assertThat(canMoveEarlier(vm.pages, 0)).isFalse()
        assertThat(canMoveLater(vm.pages, 0)).isTrue()
        assertThat(canMoveLater(vm.pages, 2)).isFalse()
        assertThat(canMoveEarlier(vm.pages, 2)).isTrue()
        val before = saved(id)
        vm.move(before[0], -1) // nothing to do: still first, nothing written
        assertThat(saved(id)).isEqualTo(before)
    }

    @Test fun undoRestoresPositionAndFilter() {
        val id = doc(3); val (a, b, c) = saved(id)
        store.updatePage(id, b) { it.copy(filter = PageFilter.BW, rotation = 90) }
        val vm = vm(id)
        vm.delete(b)
        assertThat(vm.ids()).containsExactly(a, c); assertThat(vm.canUndo).isTrue()
        vm.undo()
        assertThat(vm.ids()).containsExactly(a, b, c)
        assertThat(vm.pages[1].filter).isEqualTo(PageFilter.BW); assertThat(vm.pages[1].rotation).isEqualTo(90)
        clock.advance(10_000)
        assertThat(store.get(id).pages).hasSize(3) // nothing was ever written
    }

    @Test fun undoAfterMoveKeepsMovedOrder() {
        val id = doc(4); val (a, b, c, d) = saved(id); val vm = vm(id)
        vm.delete(b)
        vm.move(d, 0) // shown: a c d -> d a c
        assertThat(vm.ids()).containsExactly(d, a, c)
        vm.undo()
        assertThat(vm.ids()).containsExactly(d, a, b, c)
        assertThat(saved(id)).containsExactly(d, a, b, c)
    }

    @Test fun pendingDeleteCommitsAfter5s() {
        val id = doc(3); val (a, b, c) = saved(id); val vm = vm(id)
        vm.delete(b)
        clock.advance(4_999)
        assertThat(saved(id)).containsExactly(a, b, c)
        clock.advance(1)
        assertThat(saved(id)).containsExactly(a, c); assertThat(vm.canUndo).isFalse()
        vm.undo(); clock.advance(10_000) // too late, and nothing doubles
        assertThat(vm.ids()).containsExactly(a, c); assertThat(saved(id)).containsExactly(a, c)
    }

    @Test fun pendingDeleteCommitsOnLeave() {
        val id = doc(3); val (a, b, c) = saved(id); val vm = vm(id)
        vm.delete(b)
        vm.onCleared()
        assertThat(saved(id)).containsExactly(a, c)
        clock.advance(10_000) // the timer is gone: no second delete
        vm.onCleared()
        assertThat(saved(id)).containsExactly(a, c)
    }

    @Test fun secondDeleteCommitsFirst() {
        val id = doc(4); val (a, b, c, d) = saved(id); val vm = vm(id)
        vm.delete(b)
        vm.delete(c)
        assertThat(saved(id)).containsExactly(a, c, d) // b is gone for good, c is pending
        assertThat(vm.ids()).containsExactly(a, d)
        vm.undo()
        assertThat(vm.ids()).containsExactly(a, c, d)
        clock.advance(10_000)
        assertThat(saved(id)).containsExactly(a, c, d)
    }

    @Test fun dragDropSavesOnce() {
        val id = doc(4); val (a, b, c, d) = saved(id)
        val vm = vm(id)
        val before = files.moves.get()
        vm.move(a, 2) // the drop: the only call the screen makes
        assertThat(files.moves.get() - before).isEqualTo(1)
        assertThat(saved(id)).containsExactly(b, c, a, d)
        assertThat(vm.ids()).containsExactly(b, c, a, d)
        assertThat(store.get(id).pages.map { it.id }).containsExactly(b, c, a, d)
    }

    @Test fun deletingLastPageAsksFirst() {
        val id = doc(1); val a = saved(id).single(); val vm = vm(id)
        vm.delete(a)
        assertThat(vm.askDeleteScan).isTrue(); assertThat(vm.ids()).containsExactly(a); assertThat(vm.canUndo).isFalse()
        assertThat(saved(id)).containsExactly(a)
        vm.dismissDeleteScan()
        assertThat(vm.askDeleteScan).isFalse(); assertThat(saved(id)).containsExactly(a)
        vm.delete(a); vm.confirmDeleteScan()
        assertThat(vm.scanDeleted).isTrue(); assertThat(store.list()).isEmpty()
    }

    @Test fun failedDeleteRestoresPageAndShowsError() {
        val id = doc(3); val (a, b, c) = saved(id); val vm = vm(id)
        vm.delete(b)
        store.deletePage(id, b) // behind its back, so the commit fails
        clock.advance(5_000)
        assertThat(vm.ids()).containsExactly(a, b, c)
        assertThat(vm.message).isEqualTo(EditMessage.SaveFailed)
    }
}
