// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.settings.ThemeStore
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class WatermarkPosition { DIAGONAL, BOTTOM_RIGHT }
enum class WatermarkStrength(val alpha: Float) { LIGHT(0.25f), MEDIUM(0.45f) }

/** What an export draws. A null watermark (the default of every new export) means off. */
data class WatermarkSpec(val text: String, val position: WatermarkPosition, val strength: WatermarkStrength)

const val MAX_WATERMARK_TEXT = 60

/** At most [MAX_WATERMARK_TEXT] characters, never cutting an emoji in half. */
fun limitWatermarkText(text: String): String {
    if (text.length <= MAX_WATERMARK_TEXT) return text
    val cut = if (text[MAX_WATERMARK_TEXT - 1].isHighSurrogate()) MAX_WATERMARK_TEXT - 1 else MAX_WATERMARK_TEXT
    return text.take(cut)
}

/** The sheet's local state. [on] can only be true while the text is not blank. */
data class WatermarkDraft(
    val text: String, val position: WatermarkPosition, val strength: WatermarkStrength, val on: Boolean = false,
) {
    val canTurnOn get() = text.isNotBlank()
    fun withOn(value: Boolean) = copy(on = value && canTurnOn)
    fun withText(value: String) = limitWatermarkText(value).let { copy(text = it, on = on && it.isNotBlank()) }
    fun spec(): WatermarkSpec? = if (on && canTurnOn) WatermarkSpec(text.trim(), position, strength) else null
}

/** Remembers the text, position and strength. Whether the watermark is on is never stored: [load] always gives off. */
class WatermarkSettings(private val store: ThemeStore) {
    fun load() = WatermarkDraft(
        limitWatermarkText(store.getString(KEY_TEXT).orEmpty()),
        WatermarkPosition.entries.firstOrNull { it.name == store.getString(KEY_POSITION) } ?: WatermarkPosition.DIAGONAL,
        WatermarkStrength.entries.firstOrNull { it.name == store.getString(KEY_STRENGTH) } ?: WatermarkStrength.LIGHT,
    )

    fun save(d: WatermarkDraft) {
        store.putString(KEY_TEXT, limitWatermarkText(d.text))
        store.putString(KEY_POSITION, d.position.name)
        store.putString(KEY_STRENGTH, d.strength.name)
    }

    private companion object {
        const val KEY_TEXT = "wm_text"
        const val KEY_POSITION = "wm_position"
        const val KEY_STRENGTH = "wm_strength"
    }
}

/**
 * Where and how big to draw. Units are the page's own (pixels or points). [x], [y] are the pivot: for DIAGONAL the page
 * centre, with the text centred on it and turned by [angleDeg] (negative: bottom-left to top-right, as Canvas.rotate);
 * for BOTTOM_RIGHT the right end of the baseline, with no turn.
 */
data class WatermarkLayout(val fontSize: Float, val angleDeg: Float, val x: Float, val y: Float)

/** [measure] gives the width of a text at a font size. */
fun watermarkLayout(pageW: Float, pageH: Float, text: String, measure: (String, Float) -> Float, position: WatermarkPosition): WatermarkLayout {
    val perUnit = (measure(text, 100f) / 100f).coerceAtLeast(1e-6f) // text width per 1 unit of font size
    if (position == WatermarkPosition.BOTTOM_RIGHT) {
        val size = minOf(0.03f * pageH, 0.9f * pageW / perUnit)
        return WatermarkLayout(size, 0f, pageW * 0.96f, pageH * 0.96f)
    }
    val theta = atan(pageH / pageW)
    val c = cos(theta); val s = sin(theta)
    // The text is 70% of the diagonal wide, at most 12% of the short side tall, and its turned box (width m, height 1 per unit) stays in the page.
    val size = minOf(
        0.7f * hypot(pageW, pageH) / perUnit, 0.12f * minOf(pageW, pageH),
        pageW / (perUnit * c + s), pageH / (perUnit * s + c),
    )
    return WatermarkLayout(size, -Math.toDegrees(theta.toDouble()).toFloat(), pageW / 2, pageH / 2)
}
