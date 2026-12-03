// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.text

import androidx.lifecycle.ViewModelStore
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class CopyTextTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined) // runs each step at once
    private val pages = listOf("a", "b", "c").map { StoredPage(it, "$it.jpg", null) }
    private fun text(s: String) = PageText(emptyList(), s)
    private fun vm(recognise: suspend (StoredPage) -> PageText) = CopyTextViewModel({ pages }, recognise, scope).also { it.load("eng+spa") }

    @Test fun textJoinedInPageOrder() {
        val vm = vm { text("text ${it.id} ") }
        assertThat(vm.finished).isTrue()
        assertThat(vm.allText()).isEqualTo("text a\n\ntext b\n\ntext c")
        assertThat(vm.canCopy).isTrue()
    }

    @Test fun emptyResultShowsNoText() {
        val vm = vm { text("  ") }
        assertThat(vm.noText).isTrue()
        assertThat(vm.canCopy).isFalse()
        assertThat(vm.allText()).isEmpty()
    }

    @Test fun leavingCancelsOcr() {
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val store = ViewModelStore()
        val vm = CopyTextViewModel({ pages }, {
            started.complete(Unit)
            try { CompletableDeferred<PageText>().await() } catch (e: kotlinx.coroutines.CancellationException) { cancelled = true; throw e }
        }, scope)
        store.put("k", vm)
        vm.load("eng")
        assertThat(started.isCompleted).isTrue()
        assertThat(cancelled).isFalse()
        store.clear() // the nav entry is gone
        assertThat(cancelled).isTrue()
    }

    @Test fun failedPageShownAndOthersCopied() {
        val vm = vm { if (it.id == "b") error("boom") else text("t${it.id}") }
        assertThat(vm.results[1]).isEqualTo(PageResult.Failed)
        assertThat(vm.noText).isFalse()
        assertThat(vm.canCopy).isTrue()
        assertThat(vm.allText()).isEqualTo("ta\n\ntc")
    }

    @Test fun languageChangeReloads() {
        val seen = mutableListOf<String>()
        var langs = "eng"
        val vm = CopyTextViewModel({ pages }, { seen += "$langs/${it.id}"; text("x") }, scope)
        vm.load("eng"); vm.load("eng") // the same languages again changes nothing
        assertThat(seen).containsExactly("eng/a", "eng/b", "eng/c")
        langs = "spa"; vm.load("spa")
        assertThat(seen.takeLast(3)).containsExactly("spa/a", "spa/b", "spa/c")
        assertThat(vm.finished).isTrue()
    }

    @Test fun cachedPagesAppearImmediately() {
        val gate = CompletableDeferred<PageText>()
        val vm = vm { if (it.id == "a") text("cached") else gate.await() }
        assertThat(vm.results[0]).isEqualTo(PageResult.Done("cached"))
        assertThat(vm.results[1]).isEqualTo(PageResult.Waiting)
        assertThat(vm.current).isEqualTo(2)
        assertThat(vm.total).isEqualTo(3)
        assertThat(vm.canCopy).isFalse() // not until every page is done
        gate.complete(text("rest"))
        assertThat(vm.canCopy).isTrue()
    }
}
