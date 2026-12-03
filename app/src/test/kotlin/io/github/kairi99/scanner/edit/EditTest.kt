// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.StorageException
import io.github.kairi99.scanner.storage.StoredPage
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class EditTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ids = AtomicLong()
    private val time = AtomicLong(1_000)
    private val store by lazy { DocumentStore(tmp.root, { time.incrementAndGet() }, newId = { UUID(0, ids.incrementAndGet()) }) }
    private val photo: (File) -> Unit = { it.writeText("jpeg") }

    private fun doc(pages: Int, card: Boolean = false): String {
        val d = store.create("Test")
        repeat(pages) {
            val p = store.addPage(d.id, photo, null).pages.last()
            if (card) {
                store.updatePage(d.id, p.id) { it.copy(idCard = true) }
                store.addCardBack(d.id, p.id, photo, null)
            }
        }
        return d.id
    }

    @Test fun rotateCyclesClockwise() {
        val id = doc(1, card = true)
        val a = EditActions(store, id)
        val page = store.get(id).pages.single()
        val seen = mutableListOf<Int>()
        repeat(5) { seen += a.rotate(page.id, CardSide.FRONT).pages.single().rotation }
        assertThat(seen).containsExactly(90, 180, 270, 0, 90)
        val back = mutableListOf<Int>()
        repeat(5) { back += a.rotate(page.id, CardSide.BACK).pages.single().back!!.rotation }
        assertThat(back).containsExactly(90, 180, 270, 0, 90)
        assertThat(store.get(id).pages.single().rotation).isEqualTo(90) // the back never moved the front
    }

    @Test fun rotatingTheBackOfAPageWithoutOneChangesNothing() {
        val id = doc(1)
        val page = store.get(id).pages.single()
        assertThat(EditActions(store, id).rotate(page.id, CardSide.BACK).pages.single()).isEqualTo(page)
    }

    @Test fun setFilterChangesOnlyThatPage() {
        val id = doc(2)
        val (p1, p2) = store.get(id).pages
        val after = EditActions(store, id).setFilter(p1.id, PageFilter.ECO)
        assertThat(after.pages.map { it.filter }).containsExactly(PageFilter.ECO, p2.filter)
        assertThat(store.get(id)).isEqualTo(after)
    }

    @Test fun applyToAllSetsEveryPage() {
        val id = doc(3)
        val after = EditActions(store, id).applyFilterToAll(PageFilter.BW)
        assertThat(after.pages.map { it.filter }).containsOnly(PageFilter.BW)
        assertThat(store.get(id).pages.map { it.filter }).containsOnly(PageFilter.BW)
    }

    @Test fun applyToAllOfferedOnlyWithManyPages() {
        assertThat(offerApplyToAll(0)).isFalse()
        assertThat(offerApplyToAll(1)).isFalse()
        assertThat(offerApplyToAll(2)).isTrue()
    }

    @Test fun editTitleNumbers() {
        assertThat(editTitleNumbers(0, 3)).isEqualTo(1 to 3)
        assertThat(editTitleNumbers(2, 3)).isEqualTo(3 to 3)
        assertThat(editTitleNumbers(7, 3)).isEqualTo(3 to 3) // never past the last page
    }

    @Test fun onlyACardWithABackAsksForASide() {
        val plain = StoredPage("p", "page-a.jpg", null)
        assertThat(needsSideChoice(plain)).isFalse()
        assertThat(needsSideChoice(plain.copy(idCard = true))).isFalse()
        assertThat(needsSideChoice(plain.copy(idCard = true, back = io.github.kairi99.scanner.storage.StoredSide("page-b.jpg", null)))).isTrue()
    }

    @Test fun missingDocumentIsNotFound() {
        assertThatThrownBy { EditActions(store, UUID(0, 99).toString()).load() }.isInstanceOf(StorageException.NotFound::class.java)
    }
}
