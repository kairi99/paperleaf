// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlin.math.abs
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class LayoutDetectorTest {
    @Test fun nmsMatchesPythonReference() {
        val text = javaClass.getResource("/layout/nms_fixture.json")!!.readText()
        val pages = Json.parseToJsonElement(text).jsonObject
        assertEquals(2, pages.size)
        for ((name, p) in pages) {
            p as JsonObject
            val n = p["n"]!!.jsonPrimitive.int
            val idx = p["idx"]!!.jsonArray.map { it.jsonPrimitive.int }
            val boxes = Array(n) { FloatArray(4) }
            // box rows the Python run never listed can't pass the 0.025 score filter, so their values don't matter
            idx.forEachIndexed { k, i -> p["boxes"]!!.jsonArray[k].jsonArray.forEachIndexed { j, v -> boxes[i][j] = v.jsonPrimitive.float } }
            val scores = p["scores"]!!.jsonArray.map { cls ->
                FloatArray(n).also { arr -> cls.jsonArray.forEach { e -> arr[e.jsonArray[0].jsonPrimitive.int] = e.jsonArray[1].jsonPrimitive.float } }
            }.toTypedArray()
            val got = nmsRows(boxes, scores)
            val want = p["expected"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.float } }
            assertEquals(name, want.size, got.size)
            want.forEachIndexed { i, w ->
                assertEquals("$name row $i class", w[0].toInt(), got[i].cls)
                assertTrue("$name row $i score", abs(w[1] - got[i].score) < 1e-4)
                for (j in 0..3) assertTrue("$name row $i box $j: ${w[2 + j]} vs ${got[i].box[j]}", abs(w[2 + j] - got[i].box[j]) < 1e-4)
            }
        }
    }

    @Test fun labelMappingCoversAllIds() {
        val kinds = (0 until LAYOUT_CLASSES).map { kindOfLabel(it) }
        assertEquals(setOf(1, 7, 16, 18, 20, 21), (0 until LAYOUT_CLASSES).filter { kinds[it] == AreaKind.PICTURE }.toSet())
        assertEquals(listOf(8), (0 until LAYOUT_CLASSES).filter { kinds[it] == AreaKind.TABLE })
        assertEquals(listOf(11), (0 until LAYOUT_CLASSES).filter { kinds[it] == AreaKind.TITLE })
        assertEquals(listOf(0), (0 until LAYOUT_CLASSES).filter { kinds[it] == AreaKind.HEADING })
        assertTrue(kinds.none { it == AreaKind.OTHER })
        assertEquals(AreaKind.OTHER, kindOfLabel(23))
        assertEquals(AreaKind.OTHER, kindOfLabel(-1))
    }

    @Test fun detectionsFilterScoreAndScaleToPage() {
        val rows = listOf(
            NmsRow(2, 0.9f, floatArrayOf(100f, 50f, 300f, 150f)),
            NmsRow(2, 0.39f, floatArrayOf(0f, 0f, 10f, 10f)),
            NmsRow(8, 0.4f, floatArrayOf(-5f, 0f, 400f, 200f)),
        )
        val d = detectionsOf(rows, 400, 200)
        assertEquals(2, d.size)
        assertEquals(AreaKind.TEXT, d[0].kind)
        assertEquals(listOf(0.25, 0.25, 0.75, 0.75), d[0].box)
        assertEquals(listOf(0.0, 0.0, 1.0, 1.0), d[1].box)
    }

    @Test fun ocrConfidenceOldCacheLoads() {
        val old = """{"words":[{"text":"hi","box":[0.1,0.1,0.2,0.2]}],"text":"hi"}"""
        val t = Json { ignoreUnknownKeys = true }.decodeFromString(PageText.serializer(), old)
        assertEquals(100f, t.words.single().conf, 0f)
        val round = Json.decodeFromString(PageText.serializer(), Json.encodeToString(PageText.serializer(), PageText(listOf(OcrWord("a", listOf(0.0, 0.0, 1.0, 1.0), 42.5f)), "a")))
        assertEquals(42.5f, round.words.single().conf, 0f)
    }
}
