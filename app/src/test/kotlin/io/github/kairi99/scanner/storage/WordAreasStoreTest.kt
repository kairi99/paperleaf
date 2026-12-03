// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.word.AreaKind
import io.github.kairi99.scanner.render.editKey
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class WordAreasStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ids = AtomicLong()
    private val time = AtomicLong(1_000)
    private fun store() = DocumentStore(tmp.root, { time.incrementAndGet() }, newId = { UUID(0, ids.incrementAndGet()) })
    private fun photo(): (File) -> Unit = { it.writeText("jpeg") }
    private fun docDir(doc: StoredDocument) = File(tmp.root, "documents/${doc.id}")
    private val quad = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)

    private fun areas(key: String) = StoredWordAreas(
        key,
        listOf(StoredArea(listOf(0.1, 0.1, 0.5, 0.5), "TEXT", true), StoredArea(listOf(0.5, 0.5, 0.9, 0.9), "TABLE", false)),
        setOf("EMPTY_PAGE"),
    )

    /** A saved page that already has fresh area choices. */
    private fun withAreas(s: DocumentStore): Pair<StoredDocument, StoredPage> {
        val doc = s.create("A")
        val page = s.addPage(doc.id, photo(), quad).pages.single()
        val saved = s.setWordAreas(doc.id, page.id, areas(editKey(page)))
        return saved to saved.pages.single()
    }

    @Test fun choicesKeptOnFilterChange() {
        val s = store()
        val (doc, page) = withAreas(s)
        val changed = s.updatePage(doc.id, page.id) { it.copy(filter = PageFilter.entries.first { e -> e != it.filter }) }.pages.single()
        assertThat(changed.filter).isNotEqualTo(page.filter)
        assertThat(changed.freshWordAreas()).isEqualTo(areas(editKey(page)))
        assertThat(store().get(doc.id).pages.single().freshWordAreas()).isNotNull()
    }

    @Test fun languageChangeKeepsChoices() {
        // OCR languages are not part of the page or of editKey, so nothing about a page changes with them.
        val (_, page) = withAreas(store())
        assertThat(page.freshWordAreas()?.geometryKey).isEqualTo(editKey(page))
    }

    @Test fun choicesResetOnCornerChange() {
        val s = store()
        val (doc, page) = withAreas(s)
        val changed = s.updatePage(doc.id, page.id) { it.copy(corners = listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0)) }.pages.single()
        assertThat(changed.wordAreas).isNotNull() // kept on disk, but never used
        assertThat(changed.freshWordAreas()).isNull()
        val rotated = s.updatePage(doc.id, page.id) { it.copy(rotation = 90) }.pages.single()
        assertThat(rotated.freshWordAreas()).isNull()
    }

    @Test fun choicesResetOnRetake() {
        val s = store()
        val (doc, page) = withAreas(s)
        val retaken = s.replacePhoto(doc.id, page.id, CardSide.FRONT, photo(), quad).pages.single()
        assertThat(retaken.freshWordAreas()).isNull()
    }

    @Test fun oldFilesStillLoad() {
        val doc = store().create("A")
        val photo = "page-${UUID(9, 9)}.jpg"
        File(docDir(doc), photo).writeText("x")
        File(docDir(doc), "document.json").writeText(
            """{"formatVersion":1,"id":"${doc.id}","name":"A","createdAt":1,"pages":[{"id":"${UUID(7, 7)}","photo":"$photo","corners":null,"rotation":0}]}"""
        )
        val page = (store().list().single() as DocumentEntry.Ok).doc.pages.single()
        assertThat(page.wordAreas).isNull()
        assertThat(page.freshWordAreas()).isNull()
    }

    private fun loadWith(areasJson: String): DocumentEntry {
        val doc = store().create("A")
        val photo = "page-${UUID(9, 9)}.jpg"
        File(docDir(doc), photo).writeText("x")
        File(docDir(doc), "document.json").writeText(
            """{"formatVersion":1,"id":"${doc.id}","name":"A","createdAt":1,"pages":[{"id":"${UUID(7, 7)}","photo":"$photo","corners":null,"wordAreas":$areasJson}]}"""
        )
        return store().list().single()
    }

    @Test fun invalidWordAreasDroppedNotDamaged() {
        for (bad in listOf(
            """{"geometryKey":"k","areas":[{"box":[0.5,0.5,0.2,0.9],"kind":"TEXT","asText":true}]}""", // x0 >= x1
            """{"geometryKey":"k","areas":[{"box":[0.1,0.1,0.2],"kind":"TEXT","asText":true}]}""", // 3 values
            """{"geometryKey":"k","areas":[{"box":[0.1,0.1,1.5,0.9],"kind":"TEXT","asText":true}]}""", // out of range
            """{"geometryKey":"k","areas":[{"box":[0.1,0.1,0.5,0.9],"kind":"TABLE","asText":true}]}""", // table as text
        )) {
            val e = loadWith(bad)
            assertThat(e).isInstanceOf(DocumentEntry.Ok::class.java)
            assertThat((e as DocumentEntry.Ok).doc.pages.single().wordAreas).isNull()
            tmp.root.deleteRecursively(); tmp.root.mkdirs()
        }
    }

    @Test fun unknownKindLoadsAsOther() {
        val e = loadWith(
            """{"geometryKey":"k","areas":[{"box":[0.1,0.1,0.5,0.9],"kind":"FORMULA","asText":false}],"flags":["FUTURE_FLAG"]}"""
        )
        val stored = (e as DocumentEntry.Ok).doc.pages.single().wordAreas!!
        assertThat(stored.areas.single().areaKind()).isEqualTo(AreaKind.OTHER)
        assertThat(stored.areaFlags()).isEmpty()
    }

    @Test fun tableCannotBeSetToText() {
        val s = store()
        val (doc, page) = withAreas(s)
        assertThatThrownBy { s.setAreaChoice(doc.id, page.id, 1, true) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { s.setWordAreas(doc.id, page.id, areas("k").let { it.copy(areas = it.areas.map { a -> a.copy(asText = true) }) }) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(s.get(doc.id).pages.single().wordAreas!!.areas[1].asText).isFalse()
    }

    @Test fun choiceIsSavedAndNoOpWritesNothing() {
        val s = store()
        val (doc, page) = withAreas(s)
        val json = File(docDir(doc), "document.json")
        val before = json.readBytes().toList()
        s.setAreaChoice(doc.id, page.id, 0, true) // already true
        assertThat(json.readBytes().toList()).isEqualTo(before)
        val out = s.setAreaChoice(doc.id, page.id, 0, false).pages.single()
        assertThat(out.wordAreas!!.areas[0].asText).isFalse()
        assertThat(store().get(doc.id).pages.single().wordAreas!!.areas[0].asText).isFalse()
    }

    @Test fun staleChoiceWriteIsIgnored() {
        val s = store()
        val (doc, page) = withAreas(s)
        val moved = s.updatePage(doc.id, page.id) { it.copy(rotation = 180) }
        val json = File(docDir(doc), "document.json")
        val before = json.readBytes().toList()
        assertThat(s.setAreaChoice(doc.id, page.id, 0, false)).isEqualTo(moved)
        assertThat(json.readBytes().toList()).isEqualTo(before)
    }
}
