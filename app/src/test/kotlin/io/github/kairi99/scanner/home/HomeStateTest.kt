// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.home

import io.github.kairi99.scanner.nav.Routes
import io.github.kairi99.scanner.nav.shouldLeaveCamera
import io.github.kairi99.scanner.storage.DocumentStore
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class HomeStateTest {
    @get:Rule val tmp = TemporaryFolder()

    private val utc = ZoneId.of("UTC")
    private val en = Locale.ENGLISH
    private val es = Locale.forLanguageTag("es-MX")
    private fun at(date: String) = Instant.parse("${date}T12:00:00Z").toEpochMilli()
    private val now = at("2026-12-01")

    private val time = AtomicLong(0)
    private fun store(): DocumentStore = DocumentStore(tmp.root, { time.get() })
    private fun scan(s: DocumentStore, name: String, date: String, pages: Int): String {
        time.set(at(date))
        val doc = s.create(name)
        repeat(pages) { s.addPage(doc.id, { f: File -> f.writeText("jpeg") }, null) }
        return doc.id
    }
    private fun state(s: DocumentStore, locale: Locale = en) = buildHomeState(s.list(), now, locale, utc)

    @Test fun listsNewestFirstWithNamePageCountAndDate() {
        val s = store()
        scan(s, "Old", "2026-11-02", 1)
        scan(s, "Rental agreement", "2026-11-28", 3)
        val rows = state(s).rows.map { it as HomeRow.Scan }
        assertThat(rows.map { it.name }).containsExactly("Rental agreement", "Old")
        assertThat(rows[0].pageCount).isEqualTo(3)
        assertThat(rows[0].date).isEqualTo("28 Nov")
        assertThat(rows[0].firstPage.id).isNotEmpty()
        assertThat(state(s).isEmpty).isFalse()
    }

    @Test fun cameraReturnShowsNewDocumentFirst() {
        val s = store()
        scan(s, "Before", "2026-11-20", 1)
        assertThat(state(s).rows).hasSize(1)
        scan(s, "Just scanned", "2026-12-01", 2) // what the camera session saves
        assertThat((state(s).rows.first() as HomeRow.Scan).name).isEqualTo("Just scanned")
    }

    @Test fun emptyStoreIsEmptyState() {
        assertThat(state(store()).isEmpty).isTrue()
    }

    @Test fun documentsWithNoPagesAreHidden() {
        val s = store()
        scan(s, "Empty", "2026-11-28", 0)
        assertThat(state(s).isEmpty).isTrue()
        scan(s, "Real", "2026-11-27", 1)
        assertThat(state(s).rows).hasSize(1)
    }

    @Test fun damagedRowComesAfterValidOnesAndIsNotChanged() {
        val s = store()
        val id = scan(s, "Good", "2026-11-28", 1)
        val bad = File(tmp.root, "documents/00000000-0000-0000-0000-0000000000ff").apply { mkdirs() }
        File(bad, "document.json").writeText("{ not json")
        val before = bad.listFiles()!!.map { it.name to it.readText() }
        val rows = state(s).rows
        assertThat(rows[0]).isInstanceOf(HomeRow.Scan::class.java)
        assertThat((rows[1] as HomeRow.Broken).folder).isEqualTo(bad.name)
        assertThat(bad.listFiles()!!.map { it.name to it.readText() }).isEqualTo(before)
        assertThat(File(tmp.root, "documents/$id").exists()).isTrue()
        assertThat(state(s).isEmpty).isFalse()
    }

    @Test fun dateWithoutYearInThisYearAndWithYearOtherwise() {
        assertThat(shortDate(at("2026-01-05"), now, en, utc)).isEqualTo("5 Jan")
        assertThat(shortDate(at("2025-11-28"), now, en, utc)).isEqualTo("28 Nov 2025")
    }

    @Test fun datesUseSpanishMonthsAndTheGivenZone() {
        assertThat(shortDate(at("2026-11-28"), now, es, utc)).isEqualTo("28 nov")
        assertThat(shortDate(at("2025-03-01"), now, Locale.forLanguageTag("es"), utc)).isEqualTo("1 mar 2025")
        val late = Instant.parse("2026-11-28T23:30:00Z").toEpochMilli()
        assertThat(shortDate(late, now, en, ZoneId.of("Asia/Tokyo"))).isEqualTo("29 Nov")
        assertThat(shortDate(late, now, en, utc)).isEqualTo("28 Nov")
    }

    @Test fun rowLabelIsOneSentenceInBothLanguages() {
        assertThat(rowLabel("Rental agreement", "3 pages", "28 Nov")).isEqualTo("Rental agreement, 3 pages, 28 Nov")
        assertThat(rowLabel("Contrato", "1 página", "28 nov")).isEqualTo("Contrato, 1 página, 28 nov")
    }

    @Test fun onlyFirstAndLastRowsRoundTheCard() {
        assertThat(cardEnds(0, 3)).isEqualTo(true to false)
        assertThat(cardEnds(1, 3)).isEqualTo(false to false)
        assertThat(cardEnds(2, 3)).isEqualTo(false to true)
        assertThat(cardEnds(0, 1)).isEqualTo(true to true)
    }

    @Test fun rowKeysAreUniqueIdsAndFolders() {
        val s = store()
        scan(s, "A", "2026-11-28", 1); scan(s, "B", "2026-11-27", 1)
        File(tmp.root, "documents/00000000-0000-0000-0000-0000000000ff").apply { mkdirs(); File(this, "document.json").writeText("{") }
        assertThat(state(s).rows.map { it.key }.toSet()).hasSize(3)
    }

    @Test fun rowSubtitleHasPagesAndDate() {
        assertThat(rowSubtitle("3 páginas", "28 nov")).isEqualTo("3 páginas · 28 nov")
    }

    @Test fun cameraIsLeftOnlyWhileItIsShown() {
        assertThat(shouldLeaveCamera(Routes.CAMERA)).isTrue()
        assertThat(shouldLeaveCamera(Routes.HOME)).isFalse() // a second Done tap must not pop Home
        assertThat(shouldLeaveCamera(null)).isFalse()
    }
}
