// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

class LayoutAreasTest {
    private fun det(kind: AreaKind, x0: Double, y0: Double, x1: Double, y1: Double, score: Double = 0.9) =
        Detected(kind, score, listOf(x0, y0, x1, y1))

    private fun word(t: String, x0: Double, y0: Double, x1: Double, y1: Double, conf: Float = 95f) =
        OcrWord(t, listOf(x0, y0, x1, y1), conf)

    private fun page(vararg w: OcrWord) = PageText(w.toList(), w.joinToString(" ") { it.text })

    @Test fun twoColumnsReadLeftThenRight() {
        // given right column first, and the left column's second block lower than the right's first
        val d = listOf(
            det(AreaKind.TEXT, 0.55, 0.1, 0.9, 0.3), det(AreaKind.TEXT, 0.1, 0.5, 0.45, 0.7),
            det(AreaKind.TEXT, 0.1, 0.1, 0.45, 0.3), det(AreaKind.TEXT, 0.55, 0.5, 0.9, 0.7),
        )
        val order = buildAreas(d, page(), false).areas.map { it.box[0] to it.box[1] }
        assertEquals(listOf(0.1 to 0.1, 0.1 to 0.5, 0.55 to 0.1, 0.55 to 0.5), order)
    }

    @Test fun fullWidthHeadingSplitsBands() {
        val d = listOf(
            det(AreaKind.TEXT, 0.55, 0.15, 0.9, 0.3), det(AreaKind.TEXT, 0.1, 0.15, 0.45, 0.3),
            det(AreaKind.HEADING, 0.05, 0.4, 0.95, 0.45),
            det(AreaKind.TEXT, 0.55, 0.5, 0.9, 0.9), det(AreaKind.TEXT, 0.1, 0.5, 0.45, 0.9),
        )
        val order = buildAreas(d, page(), false).areas.map { it.kind to it.box[0] }
        assertEquals(
            listOf(AreaKind.TEXT to 0.1, AreaKind.TEXT to 0.55, AreaKind.HEADING to 0.05, AreaKind.TEXT to 0.1, AreaKind.TEXT to 0.55),
            order,
        )
    }

    @Test fun overlapsDoNotRepeatText() {
        val w = word("hello", 0.12, 0.12, 0.2, 0.15)
        // same-kind box mostly inside another is merged; text boxes inside a picture belong to the picture
        val d = listOf(
            det(AreaKind.TEXT, 0.1, 0.1, 0.5, 0.3, 0.9), det(AreaKind.TEXT, 0.1, 0.1, 0.45, 0.28, 0.6),
            det(AreaKind.PICTURE, 0.1, 0.5, 0.9, 0.9), det(AreaKind.TEXT, 0.2, 0.6, 0.5, 0.7),
        )
        val inPic = word("inpic", 0.3, 0.65, 0.4, 0.68)
        val r = buildAreas(d, page(w, inPic), false).areas
        assertEquals(2, r.size)
        assertEquals(listOf("hello"), r.first { it.kind == AreaKind.TEXT }.words.map { it.text })
        assertEquals(listOf("inpic"), r.first { it.kind == AreaKind.PICTURE }.words.map { it.text })
        assertEquals(2, r.sumOf { it.words.size })
    }

    @Test fun missedTextBecomesArea() {
        val d = listOf(det(AreaKind.TEXT, 0.1, 0.1, 0.9, 0.2))
        val inside = word("in", 0.2, 0.12, 0.3, 0.16)
        val a = word("miss", 0.1, 0.6, 0.2, 0.63); val b = word("ing", 0.22, 0.6, 0.3, 0.63) // one line
        val c = word("later", 0.1, 0.63, 0.2, 0.66) // next line, close
        val far = word("far", 0.1, 0.9, 0.2, 0.93)
        val r = buildAreas(d, page(inside, a, b, c, far), false).areas
        assertEquals(3, r.size)
        assertTrue(r.all { it.kind == AreaKind.TEXT && it.asText })
        val gap = r.first { it.words.any { w -> w.text == "miss" } }
        assertEquals(listOf("miss", "ing", "later"), gap.words.map { it.text })
        assertEquals(5, r.sumOf { it.words.size })
    }

    @Test fun lowConfidenceStartsAsPicture() {
        val d = listOf(det(AreaKind.TEXT, 0.1, 0.1, 0.5, 0.2), det(AreaKind.TITLE, 0.1, 0.3, 0.5, 0.4))
        val low = word("zz", 0.12, 0.12, 0.2, 0.15, conf = (LOW_CONFIDENCE_LIMIT - 20).toFloat())
        val ok = word("Title", 0.12, 0.32, 0.2, 0.35, conf = LOW_CONFIDENCE_LIMIT.toFloat())
        val r = buildAreas(d, page(low, ok), false).areas
        assertFalse(r.first { it.kind == AreaKind.TEXT }.asText)
        assertTrue(r.first { it.kind == AreaKind.TITLE }.asText)
    }

    @Test fun tableCannotBeText() {
        val r = buildAreas(listOf(det(AreaKind.TABLE, 0.1, 0.1, 0.9, 0.5)), page(word("a", 0.2, 0.2, 0.3, 0.25)), false).areas
        assertFalse(r.single().asText)
        assertFalse(r.single().canBeText)
        assertTrue(WordArea(listOf(0.0, 0.0, 1.0, 1.0), AreaKind.TEXT, true, emptyList()).canBeText)
    }

    @Test fun idCardSidesArePictures() {
        val sides = listOf(listOf(0.2, 0.1, 0.8, 0.4), listOf(0.2, 0.55, 0.8, 0.85))
        val r = buildAreas(null, page(word("name", 0.3, 0.2, 0.4, 0.25)), true, sides)
        assertEquals(emptySet<AreaFlag>(), r.flags)
        assertEquals(listOf(AreaKind.PICTURE, AreaKind.PICTURE), r.areas.map { it.kind })
        assertTrue(r.areas.none { it.asText })
        assertEquals(sides, r.areas.map { it.box })
    }

    @Test fun noAreasMeansWholePagePicture() {
        val r = buildAreas(emptyList(), page(), false)
        assertEquals(setOf(AreaFlag.EMPTY_PAGE), r.flags)
        val a = r.areas.single()
        assertEquals(AreaKind.PICTURE, a.kind); assertFalse(a.asText); assertEquals(listOf(0.0, 0.0, 1.0, 1.0), a.box)
    }

    @Test fun layoutFailureMeansOneTextArea() {
        val r = buildAreas(null, page(word("a", 0.2, 0.2, 0.3, 0.25)), false)
        assertEquals(setOf(AreaFlag.LAYOUT_FAILED), r.flags)
        val a = r.areas.single()
        assertEquals(AreaKind.TEXT, a.kind); assertTrue(a.asText); assertEquals(listOf(0.0, 0.0, 1.0, 1.0), a.box)
        assertNotNull(a.words.singleOrNull())
    }
}
