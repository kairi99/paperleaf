// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.settings.ThemeStore
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class WatermarkTest {
    private class FakeStore(val map: MutableMap<String, String> = mutableMapOf()) : ThemeStore {
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
    }
    private val measure = { t: String, size: Float -> 0.55f * size * t.length }
    private val mm = 72f / 25.4f

    @Test fun watermarkOffForEachNewExport() {
        val store = FakeStore()
        val settings = WatermarkSettings(store)
        settings.save(WatermarkDraft("Secreto", WatermarkPosition.BOTTOM_RIGHT, WatermarkStrength.MEDIUM, on = true))
        assertThat(WatermarkSettings(store).load().on).isFalse()
        assertThat(WatermarkSettings(store).load().text).isEqualTo("Secreto")
        assertThat(ExportRequest("d", "n", setOf(ExportFormat.PDF)).watermark).isNull()
        assertThat(WatermarkSettings(store).load().spec()).isNull()
    }

    @Test fun emptyTextCannotTurnOn() {
        val d = WatermarkDraft("", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT)
        assertThat(d.canTurnOn).isFalse()
        assertThat(d.withOn(true).on).isFalse()
        assertThat(d.copy(text = "   ").withOn(true).on).isFalse()
        val on = d.withText("Hola").withOn(true)
        assertThat(on.on).isTrue()
        assertThat(on.spec()?.text).isEqualTo("Hola")
        assertThat(on.withText("  ").on).isFalse() // clearing the text turns it off
        assertThat(on.withText("  ").spec()).isNull()
    }

    @Test fun sixtyCharacterLimit() {
        assertThat(limitWatermarkText("x".repeat(100))).hasSize(60)
        assertThat(limitWatermarkText("x".repeat(60))).hasSize(60)
        assertThat(limitWatermarkText("abc")).isEqualTo("abc")
        assertThat(limitWatermarkText("x".repeat(59) + "😀")).hasSize(59) // never half an emoji
        assertThat(WatermarkDraft("", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT).withText("y".repeat(80)).text).hasSize(60)
    }

    @Test fun diagonalAlwaysFitsInsidePage() {
        val pages = listOf(210f * mm to 297f * mm, 297f * mm to 210f * mm, 80f * mm to 300f * mm, 500f to 500f)
        for ((w, h) in pages) for (text in listOf("X", "Y".repeat(60), "Confidencial")) {
            val l = watermarkLayout(w, h, text, measure, WatermarkPosition.DIAGONAL)
            assertThat(l.fontSize).isGreaterThan(0f)
            assertThat(l.angleDeg).isLessThan(0f)
            assertThat(l.fontSize).isLessThanOrEqualTo(0.12f * minOf(w, h) + 0.001f)
            val tw = measure(text, l.fontSize); val th = l.fontSize
            val a = Math.toRadians(l.angleDeg.toDouble())
            val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
            for (dx in listOf(-tw / 2, tw / 2)) for (dy in listOf(-th / 2, th / 2)) {
                xs += l.x + dx * cos(a) - dy * sin(a); ys += l.y + dx * sin(a) + dy * cos(a)
            }
            assertThat(xs.min()).describedAs("$w x $h $text left").isGreaterThanOrEqualTo(-0.01)
            assertThat(xs.max()).describedAs("$w x $h $text right").isLessThanOrEqualTo(w + 0.01)
            assertThat(ys.min()).describedAs("$w x $h $text top").isGreaterThanOrEqualTo(-0.01)
            assertThat(ys.max()).describedAs("$w x $h $text bottom").isLessThanOrEqualTo(h + 0.01)
            assertThat(l.x).isEqualTo(w / 2); assertThat(l.y).isEqualTo(h / 2)
        }
        val a4 = watermarkLayout(595f, 842f, "Confidencial", measure, WatermarkPosition.DIAGONAL)
        assertThat(a4.angleDeg).isCloseTo(-Math.toDegrees(Math.atan(842.0 / 595.0)).toFloat(), org.assertj.core.data.Offset.offset(0.001f))
        val diag = Math.hypot(595.0, 842.0)
        // a medium-length text is limited by the 70% rule, not the caps
        val tw = measure("Confidencial", a4.fontSize)
        assertThat(tw.toDouble()).isLessThanOrEqualTo(0.7 * diag + 0.01)
    }

    @Test fun bottomRightHasMargin() {
        val l = watermarkLayout(1000f, 1400f, "Hola", measure, WatermarkPosition.BOTTOM_RIGHT)
        assertThat(l.fontSize).isCloseTo(42f, org.assertj.core.data.Offset.offset(0.01f))
        assertThat(l.angleDeg).isEqualTo(0f)
        assertThat(l.x).isCloseTo(960f, org.assertj.core.data.Offset.offset(0.01f))
        assertThat(l.y).isCloseTo(1344f, org.assertj.core.data.Offset.offset(0.01f))
        val long = watermarkLayout(1000f, 1400f, "Z".repeat(60), measure, WatermarkPosition.BOTTOM_RIGHT)
        assertThat(measure("Z".repeat(60), long.fontSize)).isLessThanOrEqualTo(900.01f)
        assertThat(long.x - measure("Z".repeat(60), long.fontSize)).isGreaterThanOrEqualTo(0f)
    }

    @Test fun ocrInputHasNoWatermark() {
        val src = File("src/main/kotlin/io/github/kairi99/scanner/render/PageRenderer.kt").readText()
        val start = src.indexOf("suspend fun ocrInput")
        val end = src.indexOf("// A missing or corrupt cache file")
        assertThat(start).isGreaterThan(0); assertThat(end).isGreaterThan(start)
        assertThat(src.substring(start, end).lowercase()).doesNotContain("watermark")
        for (f in listOf("ocr/OcrService.kt", "ocr/TessEngine.kt")) {
            assertThat(File("src/main/kotlin/io/github/kairi99/scanner/$f").readText().lowercase()).describedAs(f).doesNotContain("watermark")
        }
    }

    @Test fun spanishCharactersKept() {
        val t = "Confidencial — Copia ñandú ¿?"
        val d = WatermarkDraft("", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT).withText(t).withOn(true)
        assertThat(d.text).isEqualTo(t)
        assertThat(d.spec()?.text).isEqualTo(t)
        assertThat(measure(t, 10f)).isGreaterThan(0f)
        assertThat(watermarkLayout(595f, 842f, t, measure, WatermarkPosition.DIAGONAL).fontSize).isGreaterThan(0f)
    }

    @Test fun settingsRememberTextNotOnOff() {
        val store = FakeStore()
        WatermarkSettings(store).save(WatermarkDraft("Copia ñ", WatermarkPosition.BOTTOM_RIGHT, WatermarkStrength.MEDIUM, on = true))
        assertThat(store.map.keys).containsExactlyInAnyOrder("wm_text", "wm_position", "wm_strength")
        val back = WatermarkSettings(store).load()
        assertThat(back).isEqualTo(WatermarkDraft("Copia ñ", WatermarkPosition.BOTTOM_RIGHT, WatermarkStrength.MEDIUM, on = false))
        assertThat(WatermarkSettings(FakeStore(mutableMapOf("wm_position" to "BOGUS", "wm_text" to "x".repeat(90)))).load())
            .isEqualTo(WatermarkDraft("x".repeat(60), WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT))
        assertThat(WatermarkStrength.LIGHT.alpha).isEqualTo(0.25f); assertThat(WatermarkStrength.MEDIUM.alpha).isEqualTo(0.45f)
    }

    @Test fun outlineDrawnBeforeFill() {
        for (st in WatermarkStrength.entries) {
            val passes = watermarkPasses(st)
            assertThat(passes).hasSize(2)
            val (outline, fill) = passes
            assertThat(outline.stroke).isTrue(); assertThat(fill.stroke).isFalse() // outline first, then the fill on top
            assertThat(outline.argb and 0xFFFFFF).isEqualTo(0xFFFFFF); assertThat(fill.argb and 0xFFFFFF).isEqualTo(0x4D4D4D)
            assertThat(outline.widthRatio).isEqualTo(0.12f)
            val alpha = Math.round(st.alpha * 255)
            assertThat(outline.argb ushr 24).isEqualTo(alpha); assertThat(fill.argb ushr 24).isEqualTo(alpha)
        }
    }
}
