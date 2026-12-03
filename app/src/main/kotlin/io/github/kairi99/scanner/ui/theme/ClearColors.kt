// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** Colours text may use. There is deliberately no tertiary: the mockup's text 3 fails 4.5:1 in light. */
enum class TextRole { Primary, Secondary, Accent, OnAccent, Danger }

/** Colours icons may use. Tertiary is for quiet icons (list chevrons) on background, card or sheet, never on a field. */
enum class IconRole { Primary, Secondary, Tertiary, Accent, OnAccent, Danger }

/**
 * Values come from the design mockup's light and dark theme variables. The variable each one comes from is named on its line.
 */
@Immutable
class ClearColors(
    val background: Color,          // --bg
    val card: Color,                // --card
    val sheet: Color,               // --sheet
    val stage: Color,               // --stage: behind a page being edited
    val field: Color,               // --field (light is translucent: draw it over background)
    val separator: Color,           // --line
    val cardRing: Color,            // --ring (light: none)
    val segmentBackground: Color,   // --seg
    val segmentSelected: Color,     // --segon
    private val text1: Color,       // --tx
    private val text2: Color,       // --tx2
    private val iconTertiary: Color,// --tx3: icons only
    val edge: Color,                // --edge (control edges, 3:1)
    val accentFill: Color,          // --ac: filled buttons and selected segments, with onAccent on top
    private val onAccent: Color,    // --onac
    private val accentContent: Color, // --acx (light: same as --ac): accent text and icons
    val selectionTint: Color,       // --sel
    private val danger: Color,      // --danger
    val statusPill: Color,          // --pill (translucent: draw over the camera)
    val scrim: Color,               // --scrim, its opaque-end colour; fades to transparent
) {
    fun text(role: TextRole): Color = when (role) {
        TextRole.Primary -> text1
        TextRole.Secondary -> text2
        TextRole.Accent -> accentContent
        TextRole.OnAccent -> onAccent
        TextRole.Danger -> danger
    }

    fun icon(role: IconRole): Color = when (role) {
        IconRole.Primary -> text1
        IconRole.Secondary -> text2
        IconRole.Tertiary -> iconTertiary
        IconRole.Accent -> accentContent
        IconRole.OnAccent -> onAccent
        IconRole.Danger -> danger
    }

    companion object {
        val Light = ClearColors(
            background = Color(0xFFF2F3F7),
            card = Color(0xFFFFFFFF),
            sheet = Color(0xFFFFFFFF),
            stage = Color(0xFFE4E7EE),
            field = Color(0xFF787D91).copy(alpha = 0.14f), // rgba(120,125,145,.14); on #f2f3f7 it looks like #e1e2e9
            separator = Color(0xFFE6E8EE),
            cardRing = Color.Transparent,
            segmentBackground = Color(0xFFECEEF3),
            segmentSelected = Color(0xFFFFFFFF),
            text1 = Color(0xFF16181D),
            text2 = Color(0xFF5B6070),
            iconTertiary = Color(0xFF7F8596),
            edge = Color(0xFF7F8596),
            accentFill = Color(0xFF0B5FD9),
            onAccent = Color(0xFFFFFFFF),
            accentContent = Color(0xFF0B5FD9),
            selectionTint = Color(0xFF0B5FD9).copy(alpha = 0.09f),
            danger = Color(0xFFC4262E),
            statusPill = Color(0xFFFFFFFF).copy(alpha = 0.92f),
            scrim = Color(0xFFFFFFFF).copy(alpha = 0.7f),
        )
        val Dark = ClearColors(
            background = Color(0xFF0D0E11),
            card = Color(0xFF181A20),
            sheet = Color(0xFF1F2229),
            stage = Color(0xFF07080A),
            field = Color(0xFF1F2229),
            separator = Color(0xFF2E313A),
            cardRing = Color(0xFF2E313A),
            segmentBackground = Color(0xFF2A2D36),
            segmentSelected = Color(0xFF454A58),
            text1 = Color(0xFFF2F3F6),
            text2 = Color(0xFFA3A9B8),
            iconTertiary = Color(0xFF8E95A6),
            edge = Color(0xFF747B8D),
            accentFill = Color(0xFF2F6FE0),
            onAccent = Color(0xFFFFFFFF),
            accentContent = Color(0xFF7AAEFF),
            selectionTint = Color(0xFF7AAEFF).copy(alpha = 0.14f),
            danger = Color(0xFFFF8F8F),
            statusPill = Color(0xFF181A20).copy(alpha = 0.92f),
            scrim = Color(0xFF0D0E11).copy(alpha = 0.75f),
        )
    }
}

/** [this] drawn over an opaque [backdrop]. */
fun Color.over(backdrop: Color): Color {
    val a = alpha
    return Color(red * a + backdrop.red * (1 - a), green * a + backdrop.green * (1 - a), blue * a + backdrop.blue * (1 - a))
}

/** WCAG 2 relative luminance of an opaque sRGB colour. */
private fun luminance(c: Color): Double {
    fun lin(v: Float): Double = v.toDouble().let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
}

/** WCAG 2 contrast ratio of two opaque colours (blend translucent ones with [over] first). */
fun contrastRatio(a: Color, b: Color): Double {
    val (hi, lo) = luminance(a).let { la -> luminance(b).let { lb -> maxOf(la, lb) to minOf(la, lb) } }
    return (hi + 0.05) / (lo + 0.05)
}
