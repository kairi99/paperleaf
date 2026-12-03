// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.home

import io.github.kairi99.scanner.storage.DocumentEntry
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.matchesSearch
import io.github.kairi99.scanner.storage.shortMonthName
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

sealed interface HomeRow {
    /** Stable list key: the document id, or the folder of a damaged one. */
    val key: String get() = when (this) { is Scan -> id; is Broken -> folder }

    /** A readable scan. [firstPage] is what the thumbnail shows. [date] is already formatted. */
    data class Scan(val id: String, val name: String, val pageCount: Int, val date: String, val firstPage: StoredPage) : HomeRow

    /** A folder that can't be read: shown, never changed. */
    data class Broken(val folder: String) : HomeRow
}

data class HomeState(val rows: List<HomeRow>) {
    val isEmpty get() = rows.isEmpty()
}

/** Valid scans in the store's order (newest first), then damaged ones. Scans with no pages have nothing to show and are left out. */
fun buildHomeState(entries: List<DocumentEntry>, nowMillis: Long, locale: Locale, zone: ZoneId) = HomeState(
    entries.mapNotNull {
        when (it) {
            is DocumentEntry.Ok -> it.doc.pages.firstOrNull()?.let { first ->
                HomeRow.Scan(it.doc.id, it.doc.name, it.doc.pages.size, shortDate(it.doc.createdAt, nowMillis, locale, zone), first)
            }
            is DocumentEntry.Damaged -> HomeRow.Broken(it.folder)
        }
    },
)

/** "28 Nov" (or "28 nov"), with the year when it is not the current year. Fixed names, like default document names. */
fun shortDate(epochMillis: Long, nowMillis: Long, locale: Locale, zone: ZoneId): String {
    val date = Instant.ofEpochMilli(epochMillis).atZone(zone)
    val text = "${date.dayOfMonth} ${shortMonthName(date.monthValue, locale)}"
    return if (date.year == Instant.ofEpochMilli(nowMillis).atZone(zone).year) text else "$text ${date.year}"
}

/** What TalkBack reads for a row, for example "Rental agreement, 3 pages, 28 Nov". */
fun rowLabel(name: String, pagesText: String, date: String) = "$name, $pagesText, $date"

/** The second line of a row, for example "3 pages · 28 Nov". */
fun rowSubtitle(pagesText: String, date: String) = "$pagesText · $date"

/** Whether row [index] of [count] has the card's rounded top and bottom corners (first and last row). */
fun cardEnds(index: Int, count: Int) = (index == 0) to (index == count - 1)

/** The rows for a search [query]: all of them when it is blank, otherwise only scans whose name matches (damaged ones have no name). */
fun visibleRows(rows: List<HomeRow>, query: String): List<HomeRow> =
    if (query.isBlank()) rows else rows.filter { it is HomeRow.Scan && matchesSearch(it.name, query) }
