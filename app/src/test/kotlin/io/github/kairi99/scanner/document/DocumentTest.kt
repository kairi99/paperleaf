// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.document

import io.github.kairi99.scanner.edit.EditMessage
import io.github.kairi99.scanner.home.HomeRow
import io.github.kairi99.scanner.home.buildHomeState
import io.github.kairi99.scanner.home.visibleRows
import io.github.kairi99.scanner.nav.Routes
import io.github.kairi99.scanner.nav.shouldLeaveDocument
import io.github.kairi99.scanner.storage.DocumentStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.Locale

class DocumentTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { DocumentStore(tmp.root, { 1_000L }) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined) // runs each step at once, so no waiting
    private fun scan(name: String, pages: Int = 2) = store.create(name).also { d -> repeat(pages) { store.addPage(d.id, { f: File -> f.writeText("jpeg") }, null) } }.id
    private fun vm(id: String) = DocumentViewModel(store, id, scope).also { it.reload() }
    private fun home() = buildHomeState(store.list(), 1_000L, Locale.ENGLISH, ZoneId.of("UTC"))

    @Test fun renameRejectsBlank() {
        val id = scan("Old")
        assertThat(canSaveName("   ")).isFalse()
        assertThat(canSaveName(" x ")).isTrue()
        val vm = vm(id)
        vm.askRename()
        vm.rename("   ")
        assertThat(store.get(id).name).isEqualTo("Old")
        assertThat(vm.askRename).isTrue()
    }

    @Test fun renameTrimsAndLimitsTo100() {
        assertThat(limitName("a".repeat(150))).hasSize(100)
        val id = scan("Old"); val vm = vm(id)
        vm.askRename(); vm.rename("  New name  ")
        assertThat(store.get(id).name).isEqualTo("New name")
        assertThat(vm.doc?.name).isEqualTo("New name")
        assertThat(vm.askRename).isFalse()
    }

    @Test fun renameKeepsPages() {
        val id = scan("Old", 3)
        val before = store.get(id).pages
        vm(id).rename("Other")
        assertThat(store.get(id).pages).isEqualTo(before)
    }

    @Test fun renameFailureKeepsDialogOpenAndShowsError() {
        val id = scan("Old"); val vm = vm(id)
        vm.askRename()
        File(tmp.root, "documents/$id").deleteRecursively()
        vm.rename("New")
        assertThat(vm.askRename).isTrue()
        assertThat(vm.message).isEqualTo(EditMessage.SaveFailed)
    }

    @Test fun deleteRemovesFromHomeList() {
        val keep = scan("Keep"); val gone = scan("Gone")
        val vm = vm(gone)
        vm.askDelete(); vm.confirmDelete()
        assertThat(vm.deleted).isTrue()
        assertThat(home().rows.map { it.key }).containsExactly(keep)
    }

    @Test fun deleteFailureStaysAndShowsError() {
        val id = scan("A"); val vm = vm(id)
        File(tmp.root, "documents/$id").deleteRecursively()
        vm.askDelete(); vm.confirmDelete()
        assertThat(vm.deleted).isFalse()
        assertThat(vm.message).isNotNull()
    }

    @Test fun deleteGoesHome() {
        assertThat(shouldLeaveDocument(Routes.DOCUMENT)).isTrue()
        assertThat(shouldLeaveDocument(Routes.HOME)).isFalse()
        assertThat(Routes.DOCUMENT).isEqualTo("document/{docId}")
    }

    @Test fun damagedHiddenWhileSearching() {
        scan("Recibo")
        val bad = File(tmp.root, "documents/00000000-0000-0000-0000-0000000000ff").apply { mkdirs() }
        File(bad, "document.json").writeText("{ not json")
        val rows = home().rows
        assertThat(visibleRows(rows, "")).hasSize(2)
        assertThat(visibleRows(rows, "  ")).hasSize(2)
        assertThat(visibleRows(rows, "recib").map { (it as HomeRow.Scan).name }).containsExactly("Recibo")
        assertThat(visibleRows(rows, "zzz")).isEmpty()
    }
}
