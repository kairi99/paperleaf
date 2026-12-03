// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import kotlin.math.max

/** Boxes wider than this share of the page split it into bands. */
const val FULL_WIDTH_SHARE = 0.6

/**
 * Bands top to bottom (a full-width area is a band of its own); inside a band the columns (areas whose sideways extents
 * overlap) left to right, each column top to bottom.
 */
fun readingOrder(areas: List<WordArea>): List<WordArea> {
    val out = mutableListOf<WordArea>()
    var band = mutableListOf<WordArea>()
    fun flush() { out += columnOrder(band); band = mutableListOf() }
    for (a in areas.sortedWith(compareBy({ it.box[1] }, { it.box[0] }))) {
        if (a.box[2] - a.box[0] > FULL_WIDTH_SHARE) { flush(); out += a } else band += a
    }
    flush()
    return out
}

private fun columnOrder(band: List<WordArea>): List<WordArea> {
    // sweep left to right: an area joins the current column while it overlaps the column's sideways extent
    val columns = mutableListOf<MutableList<WordArea>>()
    var right = Double.NEGATIVE_INFINITY
    for (a in band.sortedBy { it.box[0] }) {
        if (columns.isNotEmpty() && a.box[0] < right) { columns.last() += a; right = max(right, a.box[2]) }
        else { columns += mutableListOf(a); right = a.box[2] }
    }
    return columns.flatMap { c -> c.sortedBy { it.box[1] } }
}
