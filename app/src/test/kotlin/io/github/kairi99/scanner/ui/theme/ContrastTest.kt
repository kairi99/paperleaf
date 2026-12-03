// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.theme

import androidx.compose.ui.graphics.Color
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class ContrastTest {
    private val themes = mapOf("light" to ClearColors.Light, "dark" to ClearColors.Dark)

    @Test fun contrastFunctionMatchesKnownValues() {
        assertThat(contrastRatio(Color.Black, Color.White)).isBetween(20.99, 21.01)
        assertThat(contrastRatio(Color.White, Color.White)).isBetween(0.99, 1.01)
        // Translucent white over black is mid grey: (0.5 luminance steps) sanity check of blending.
        assertThat(Color.White.copy(alpha = 0.5f).over(Color.Black).red).isBetween(0.49f, 0.51f)
    }

    /** A text colour must reach 4.5:1 on every surface it may sit on. */
    @Test fun everyTextRoleReaches4_5() {
        for ((name, c) in themes) {
            val surfaces = mapOf(
                "background" to c.background, "card" to c.card, "sheet" to c.sheet,
                "field/background" to c.field.over(c.background), "field/card" to c.field.over(c.card),
            )
            for (role in TextRole.entries) {
                if (role == TextRole.OnAccent) continue
                val onFieldToo = role == TextRole.Primary || role == TextRole.Secondary
                for ((sn, s) in surfaces) {
                    if (!onFieldToo && sn.startsWith("field")) continue
                    assertRatio("$name ${role.name} on $sn", c.text(role), s, 4.5)
                }
            }
            assertRatio("$name OnAccent on accent fill", c.text(TextRole.OnAccent), c.accentFill, 4.5)
        }
    }

    /** Text sitting on the segmented control, over a white or black camera (pill) background. */
    @Test fun textOnSegmentedControlAndStatusPill() {
        for ((name, c) in themes) {
            assertRatio("$name secondary on segment bg", c.text(TextRole.Secondary), c.segmentBackground, 4.5)
            assertRatio("$name primary on selected segment", c.text(TextRole.Primary), c.segmentSelected, 4.5)
            assertRatio("$name onAccent on selected accent segment", c.text(TextRole.OnAccent), c.accentFill, 4.5)
            for ((camName, cam) in mapOf("white camera" to Color.White, "black camera" to Color.Black)) {
                val pill = c.statusPill.over(cam)
                assertRatio("$name primary on pill over $camName", c.text(TextRole.Primary), pill, 4.5)
                assertRatio("$name secondary on pill over $camName", c.text(TextRole.Secondary), pill, 4.5)
            }
        }
    }

    /** Icons and control edges need 3:1. The tertiary icon colour is for icons on background, card and sheet only. */
    @Test fun iconsAndControlEdgesReach3() {
        for ((name, c) in themes) {
            val surfaces = mapOf("background" to c.background, "card" to c.card, "sheet" to c.sheet)
            for ((sn, s) in surfaces) {
                for (role in IconRole.entries.filter { it != IconRole.OnAccent }) assertRatio("$name icon ${role.name} on $sn", c.icon(role), s, 3.0)
                assertRatio("$name edge on $sn", c.edge, s, 3.0)
            }
            // The icons that may sit on a field are not tertiary (light tertiary on a field is only 2.85:1).
            assertRatio("$name icon OnAccent on accent fill", c.icon(IconRole.OnAccent), c.accentFill, 3.0)
            for (role in IconRole.entries.filter { it != IconRole.Tertiary && it != IconRole.OnAccent }) {
                assertRatio("$name icon ${role.name} on field", c.icon(role), c.field.over(c.background), 3.0)
            }
            // A selected tile has an accent border (mockup .fmt.on), not the grey edge.
            assertRatio("$name accent border on selected tint", c.icon(IconRole.Accent), c.selectionTint.over(c.sheet), 3.0)
            assertRatio("$name accent text on selected tint", c.text(TextRole.Accent), c.selectionTint.over(c.sheet), 4.5)
            val pill = c.statusPill
            for (cam in listOf(Color.White, Color.Black)) {
                assertRatio("$name accent content on pill over $cam", c.icon(IconRole.Accent), pill.over(cam), 3.0)
            }
        }
    }

    /** The loading ring (accent icon colour) sits on every surface that can load, and on its pill disc over a picture. */
    @Test fun loadingRingReaches3() {
        for ((name, c) in themes) {
            val surfaces = mapOf(
                "background" to c.background, "card" to c.card, "sheet" to c.sheet, "stage" to c.stage,
                "placeholder" to c.segmentBackground, "field" to c.field.over(c.background),
            )
            for ((sn, s) in surfaces) assertRatio("$name loading ring on $sn", c.icon(IconRole.Accent), s, 3.0)
            for (cam in listOf(Color.White, Color.Black)) assertRatio("$name loading ring on disc over $cam", c.icon(IconRole.Accent), c.statusPill.over(cam), 3.0)
        }
    }

    /** The Auto-capture switch (on a card) and the selected Appearance row (tint over a card). */
    @Test fun settingsSwitchAndAppearanceRowReach3() {
        for ((name, c) in themes) {
            val p = io.github.kairi99.scanner.settings.SwitchPalette(c)
            assertRatio("$name checked track on card", p.checkedTrack, c.card, 3.0)
            assertRatio("$name checked thumb on track", p.checkedThumb, p.checkedTrack, 3.0)
            assertRatio("$name unchecked border on card", p.uncheckedBorder, c.card, 3.0)
            assertRatio("$name unchecked thumb on track", p.uncheckedThumb, p.uncheckedTrack, 3.0)
            val sel = c.selectionTint.over(c.card)
            assertRatio("$name accent text on selected row", c.text(TextRole.Accent), sel, 4.5)
            assertRatio("$name accent icon on selected row", c.icon(IconRole.Accent), sel, 3.0)
            assertRatio("$name radio mark on card", c.edge, c.card, 3.0)
            assertRatio("$name check on radio fill", c.icon(IconRole.OnAccent), c.accentFill, 3.0)
        }
    }

    /**
     * The pairs the other tests do not name: every text role on the segmented-control track, danger and accent on a field,
     * the Check-Word chip labels (12 sp semibold, so 4.5:1) and the ink dots on the white signature pad (3:1).
     * The Word watermark note is Secondary footnote text on the sheet; it is checked here by name.
     */
    @Test fun themeContrastMeetsAA() {
        for ((name, c) in themes) {
            assertRatio("$name watermark note on sheet", c.text(TextRole.Secondary), c.sheet, 4.5)
            for (role in listOf(TextRole.Primary, TextRole.Secondary, TextRole.Accent, TextRole.Danger)) {
                assertRatio("$name ${role.name} on segment track", c.text(role), c.segmentBackground, 4.5)
                assertRatio("$name ${role.name} on field/sheet", c.text(role), c.field.over(c.sheet), 4.5)
            }
            for (role in listOf(IconRole.Primary, IconRole.Secondary, IconRole.Accent, IconRole.Danger)) {
                assertRatio("$name icon ${role.name} on segment track", c.icon(role), c.segmentBackground, 3.0)
            }
            assertRatio("$name edge on field/sheet (password box)", c.edge, c.field.over(c.sheet), 3.0)
            assertRatio("$name selection border on selected card", c.icon(IconRole.Accent), c.selectionTint.over(c.card), 3.0)
        }
        for ((label, fill) in mapOf("text chip" to io.github.kairi99.scanner.word.TextBlue, "picture chip" to io.github.kairi99.scanner.word.PicturePurple)) {
            assertRatio("$label white label on fill", Color.White, fill, 4.5)
        }
        assertRatio("black ink on white pad", io.github.kairi99.scanner.signature.INK_BLACK, Color.White, 3.0)
        assertRatio("blue ink on white pad", io.github.kairi99.scanner.signature.INK_BLUE, Color.White, 3.0)
    }

    @Test fun darkAccentTextIsTheLightBlueNotTheFill() {
        assertThat(ClearColors.Dark.text(TextRole.Accent)).isEqualTo(Color(0xFF7AAEFF))
        assertThat(ClearColors.Dark.accentFill).isEqualTo(Color(0xFF2F6FE0))
        assertThat(ClearColors.Light.text(TextRole.Accent)).isEqualTo(Color(0xFF0B5FD9))
    }

    @Test fun tertiaryExistsOnlyAsAnIconRole() {
        assertThat(TextRole.entries.map { it.name }).doesNotContain("Tertiary")
        assertThat(IconRole.entries.map { it.name }).contains("Tertiary")
    }

    private fun assertRatio(label: String, fg: Color, bg: Color, min: Double) {
        val r = contrastRatio(fg, bg)
        assertThat(r).describedAs("%s = %.2f (need %.1f)", label, r, min).isGreaterThanOrEqualTo(min)
    }
}
