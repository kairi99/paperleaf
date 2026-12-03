// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.storage.StoredArea
import kotlin.math.max
import kotlin.math.min

/** What an area of a page is. Only TEXT, TITLE and HEADING can become editable text. */
enum class AreaKind { TITLE, HEADING, TEXT, PICTURE, TABLE, OTHER }

enum class AreaFlag { EMPTY_PAGE, LAYOUT_FAILED }

/** One layout box, [box] is (x0, y0, x1, y1), each 0 to 1 of the page. */
data class Detected(val kind: AreaKind, val score: Double, val box: List<Double>)

/** [asText] is the current choice (Text or Picture); [words] are the OCR words inside the area. */
data class WordArea(val box: List<Double>, val kind: AreaKind, val asText: Boolean, val words: List<OcrWord>) {
    /** A table can't be set to Text. */
    val canBeText get() = kind != AreaKind.TABLE
}

data class PageAreas(val areas: List<WordArea>, val flags: Set<AreaFlag>)

/** Mean OCR confidence (0 to 100) below which a text area starts as a Picture. Tune on real pages. */
const val LOW_CONFIDENCE_LIMIT = 50f

/** Mean word confidence (0 to 100) below which a line in a Text area is shown as a picture in Word. */
// shortcut: limit set without real handwriting pages, tune on the user's pages when they arrive
const val LINE_PICTURE_LIMIT = 60f

private const val MERGE_SHARE = 0.5
private val WHOLE_PAGE = listOf(0.0, 0.0, 1.0, 1.0)

private fun area(b: List<Double>) = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
private fun overlap(a: List<Double>, b: List<Double>) =
    max(0.0, min(a[2], b[2]) - max(a[0], b[0])) * max(0.0, min(a[3], b[3]) - max(a[1], b[1]))
private fun union(a: List<Double>, b: List<Double>) = listOf(min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3]))
private fun centre(b: List<Double>) = (b[0] + b[2]) / 2 to (b[1] + b[3]) / 2
private fun contains(b: List<Double>, w: OcrWord): Boolean {
    val (cx, cy) = centre(w.box)
    return cx >= b[0] && cx <= b[2] && cy >= b[1] && cy <= b[3]
}
private fun isTextual(k: AreaKind) = k == AreaKind.TEXT || k == AreaKind.TITLE || k == AreaKind.HEADING

/**
 * The areas of one page in reading order. [detected] are the layout boxes (score already at least 0.4), or null when the
 * layout failed (one Text area over the whole page, flag LAYOUT_FAILED). For an ID card ([idCard]) each of [sideBoxes]
 * (the side's box on the card page, x0 y0 x1 y1) is one Picture and nothing is detected; without boxes the whole page is one.
 * Rules: same-kind boxes more than half inside another merge into it; text boxes more than half inside a picture or table
 * are dropped (their words belong to it); OCR words in no area form new Text areas; text starts as Text unless its mean
 * confidence is below [LOW_CONFIDENCE_LIMIT]; no areas and no words is one whole-page Picture (EMPTY_PAGE).
 */
fun buildAreas(detected: List<Detected>?, ocr: PageText, idCard: Boolean, sideBoxes: List<List<Double>> = emptyList()): PageAreas {
    val words = ocr.words
    if (idCard) {
        val boxes = sideBoxes.ifEmpty { listOf(WHOLE_PAGE) }
        return PageAreas(boxes.map { b -> WordArea(b, AreaKind.PICTURE, false, words.filter { contains(b, it) }) }, emptySet())
    }
    if (detected == null) return PageAreas(listOf(WordArea(WHOLE_PAGE, AreaKind.TEXT, true, words)), setOf(AreaFlag.LAYOUT_FAILED))

    // best score first, so the strongest box absorbs the weaker ones
    val kept = mutableListOf<Pair<AreaKind, List<Double>>>()
    for (d in detected.sortedByDescending { it.score }) {
        val i = kept.indexOfFirst { (k, b) -> k == d.kind && overlap(b, d.box) > MERGE_SHARE * area(d.box) }
        if (i >= 0) kept[i] = d.kind to union(kept[i].second, d.box) else kept += d.kind to d.box
    }
    val solid = kept.filter { it.first == AreaKind.PICTURE || it.first == AreaKind.TABLE }
    val boxes = kept.filter { (k, b) -> k == AreaKind.PICTURE || k == AreaKind.TABLE || solid.none { (_, s) -> overlap(s, b) > MERGE_SHARE * area(b) } }

    // each word goes to the smallest area holding its centre, pictures and tables first
    val owned = List(boxes.size) { mutableListOf<OcrWord>() }
    val loose = mutableListOf<OcrWord>()
    for (w in words) {
        val i = ownerOf(w, boxes)
        if (i == null) loose += w else owned[i] += w
    }
    val areas = boxes.mapIndexed { i, (k, b) -> startingChoice(b, k, owned[i]) } + gapAreas(loose).map { startingChoice(it.first, AreaKind.TEXT, it.second) }
    if (areas.isEmpty()) return PageAreas(listOf(WordArea(WHOLE_PAGE, AreaKind.PICTURE, false, emptyList())), setOf(AreaFlag.EMPTY_PAGE))
    return PageAreas(readingOrder(areas), emptySet())
}

/** The area that owns [w]: the smallest holding its centre, pictures and tables first. */
private fun ownerOf(w: OcrWord, boxes: List<Pair<AreaKind, List<Double>>>): Int? {
    val hit = boxes.indices.filter { contains(boxes[it].second, w) }
    return hit.filter { boxes[it].first == AreaKind.PICTURE || boxes[it].first == AreaKind.TABLE }.minByOrNull { area(boxes[it].second) }
        ?: hit.minByOrNull { area(boxes[it].second) }
}

/** Saved area choices with their OCR words put back (words are not stored). Words in no area are left out: the person's boxes decide. */
fun areasWithWords(stored: List<StoredArea>, ocr: PageText): List<WordArea> {
    val boxes = stored.map { it.areaKind() to it.box }
    val owned = List(stored.size) { mutableListOf<OcrWord>() }
    for (w in ocr.words) ownerOf(w, boxes)?.let { owned[it] += w }
    return stored.mapIndexed { i, a -> WordArea(a.box, a.areaKind(), a.asText, owned[i]) }
}

private fun startingChoice(box: List<Double>, kind: AreaKind, words: List<OcrWord>): WordArea {
    val asText = isTextual(kind) && words.isNotEmpty() && words.map { it.conf }.average() >= LOW_CONFIDENCE_LIMIT
    return WordArea(box, kind, asText, words)
}

/** Loose words become lines (centres within half a line height), and lines a line height apart or closer, overlapping sideways, share an area. */
private fun gapAreas(loose: List<OcrWord>): List<Pair<List<Double>, List<OcrWord>>> {
    val lines = mutableListOf<MutableList<OcrWord>>()
    for (w in loose.sortedBy { centre(it.box).second }) {
        val line = lines.lastOrNull()
        val lb = line?.map { it.box }?.reduce(::union)
        if (line != null && lb != null && abs(centre(lb).second - centre(w.box).second) <= 0.5 * (lb[3] - lb[1])) line += w else lines += mutableListOf(w)
    }
    val groups = mutableListOf<Pair<List<Double>, MutableList<OcrWord>>>()
    for (line in lines.map { l -> l.sortedBy { it.box[0] } }) {
        val lb = line.map { it.box }.reduce(::union)
        val g = groups.lastOrNull()
        val gap = g?.let { lb[1] - it.first[3] }
        if (g != null && gap != null && gap <= lb[3] - lb[1] && min(g.first[2], lb[2]) > max(g.first[0], lb[0])) {
            groups[groups.size - 1] = union(g.first, lb) to g.second.apply { addAll(line) }
        } else groups += lb to line.toMutableList()
    }
    return groups
}

private fun abs(v: Double) = if (v < 0) -v else v
