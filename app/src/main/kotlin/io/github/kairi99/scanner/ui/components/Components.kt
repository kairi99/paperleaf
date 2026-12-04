// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.shadow
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole

private val MinTouch = 48.dp
private const val PRESSED_ALPHA = 0.78f
private const val DISABLED_ALPHA = 0.4f

/** Text that can only take a [TextRole] colour, so the failing "text 3" colour cannot be used for text. */
@Composable
fun ClearText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Clear.type.body,
    role: TextRole = TextRole.Primary,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) = Text(text, modifier, color = Clear.colors.text(role), style = style, textAlign = textAlign, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** An icon that can only take an [IconRole] colour. Pass [contentDescription] = null for purely decorative icons. */
@Composable
fun ClearIcon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, role: IconRole = IconRole.Primary) =
    Icon(icon, contentDescription, modifier, tint = Clear.colors.icon(role))

/** Clickable surface: Button role, 48 dp minimum height, dimmed while pressed, more dimmed when disabled. */
@Composable
private fun PressableBox(
    onClick: () -> Unit, enabled: Boolean, shape: Shape, modifier: Modifier = Modifier, sidePadding: Dp = ClearSpacing.l, role: Role = Role.Button,
    background: Color = Color.Transparent,
    border: BorderStroke? = null, semantic: SemanticsPropertyReceiver.() -> Unit = {}, content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed = source.collectIsPressedAsState().value
    val dim = when { !enabled -> DISABLED_ALPHA; pressed -> PRESSED_ALPHA; else -> 1f }
    Row(
        modifier.heightIn(min = MinTouch).alpha(dim).clip(shape).background(background).let { if (border != null) it.border(border, shape) else it }
            .clickable(source, null, enabled = enabled, role = role, onClick = onClick).semantics(properties = semantic)
            .padding(horizontal = sidePadding),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) =
    PressableBox(onClick, enabled, ClearShapes.Pill, modifier.heightIn(min = 56.dp), background = Clear.colors.accentFill) {
        if (icon != null) ClearIcon(icon, null, role = IconRole.OnAccent)
        ClearText(text, Modifier.padding(vertical = ClearSpacing.m), style = Clear.type.headline, role = TextRole.OnAccent, textAlign = TextAlign.Center)
    }

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) =
    PressableBox(onClick, enabled, ClearShapes.Pill, modifier.heightIn(min = 56.dp), border = BorderStroke(1.5.dp, Clear.colors.edge)) {
        if (icon != null) ClearIcon(icon, null, role = IconRole.Accent)
        ClearText(text, Modifier.padding(vertical = ClearSpacing.m), style = Clear.type.headline, role = TextRole.Accent, textAlign = TextAlign.Center)
    }

/** Text-only button (mockup .tert and .impb): 48 dp tall, accent text, no border or background. */
@Composable
fun TertiaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, fontSize: TextUnit = 15.sp) =
    PressableBox(onClick, enabled, ClearShapes.Pill, modifier) {
        if (icon != null) ClearIcon(icon, null, role = IconRole.Accent)
        ClearText(text, style = Clear.type.subhead.copy(fontSize = fontSize, fontWeight = FontWeight.SemiBold), role = TextRole.Accent)
    }

/** 48 dp round icon button. [contentDescription] is required for TalkBack; [selected] adds a filled background (not colour alone: also announced). */
@Composable
fun IconButton48(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, role: IconRole = IconRole.Accent, selected: Boolean? = null,
) {
    val c = Clear.colors
    PressableBox(
        onClick, enabled, CircleShape, modifier.size(MinTouch), sidePadding = 0.dp, // the 24 dp icon is centred in the 48 dp circle
        background = if (selected == true) c.segmentBackground else Color.Transparent,
        semantic = { this.contentDescription = contentDescription; if (selected != null) this.selected = selected },
    ) { ClearIcon(icon, null, role = role) }
}

/** Segments in a pill. The chosen one is announced as selected, drawn filled and set in semibold. */
@Composable
fun SegmentedControl(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, onCamera: Boolean = false) {
    val c = Clear.colors
    Row(modifier.clip(ClearShapes.Pill).background(if (onCamera) c.statusPill else c.segmentBackground).selectableGroup()) {
        options.forEachIndexed { i, label ->
            val on = i == selectedIndex
            // The whole 48 dp tall segment is the touch area; the visible pill inside is inset by 4 dp as in the mockup.
            Box(
                Modifier.weight(1f, fill = false).heightIn(min = MinTouch).selectable(on, role = Role.RadioButton, onClick = { onSelect(i) }).padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.heightIn(min = 40.dp).let { if (on && !onCamera) it.shadow(1.dp, ClearShapes.Pill) else it }.clip(ClearShapes.Pill)
                        .background(if (!on) Color.Transparent else if (onCamera) c.accentFill else c.segmentSelected)
                        .padding(horizontal = ClearSpacing.l),
                    contentAlignment = Alignment.Center,
                ) {
                    ClearText(
                        label, style = if (on) Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold) else Clear.type.footnote,
                        role = if (!on) TextRole.Secondary else if (onCamera) TextRole.OnAccent else TextRole.Primary, textAlign = TextAlign.Center, // wraps at large text
                    )
                }
            }
        }
    }
}

/** Rounded card holding [GroupedListRow]s. */
@Composable
fun GroupedList(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = Clear.colors
    Column(modifier.fillMaxWidth().clip(ClearShapes.Card).background(c.card).border(1.dp, c.cardRing, ClearShapes.Card)) { content() }
}

/** A list row, at least 72 dp tall like the mockup's scan rows, with a title, optional subtitle and a chevron. A null [onClick] makes a plain row: no click, no button role. */
@Composable
fun GroupedListRow(
    title: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier, subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null, showDivider: Boolean = false, showChevron: Boolean = true,
) {
    val c = Clear.colors
    val source = remember { MutableInteractionSource() }
    val pressed = source.collectIsPressedAsState().value
    Column(modifier.fillMaxWidth()) {
        if (showDivider) Box(Modifier.padding(start = 72.dp).fillMaxWidth().heightIn(min = 1.dp).background(c.separator))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 72.dp).background(if (pressed) c.segmentBackground else Color.Transparent)
                .let { if (onClick != null) it.clickable(source, null, role = Role.Button, onClick = onClick) else it }
                .padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.m), // keeps a long subtitle off the row's edge
            horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ClearText(title, style = Clear.type.body.copy(fontWeight = FontWeight.SemiBold))
                if (subtitle != null) ClearText(subtitle, style = Clear.type.footnote, role = TextRole.Secondary)
            }
            if (showChevron) ClearIcon(ClearIcons.Chevron, null, role = IconRole.Tertiary)
        }
    }
}

/** Short status message over the camera. Announced politely by TalkBack when its text changes. */
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(
        modifier.heightIn(min = 32.dp).clip(ClearShapes.Pill).background(Clear.colors.statusPill).padding(horizontal = ClearSpacing.l)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) ClearIcon(icon, null, Modifier.size(18.dp), IconRole.Accent)
        else Box(Modifier.size(8.dp).clip(CircleShape).background(Clear.colors.icon(IconRole.Accent)).clearAndSetSemantics { })
        ClearText(text, style = Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Primary)
    }
}

/** True when a [secondaryWidth] wide secondary button and the primary one, each with its natural width, fit in one row of [width]. */
fun fitsSideBySide(width: Int, secondaryWidth: Int, gap: Int, secondaryNatural: Int, primaryNatural: Int): Boolean =
    secondaryNatural <= secondaryWidth && primaryNatural <= width - secondaryWidth - gap

/**
 * The mockup's two-button row (.h-bar.two): a secondary button 136 dp wide and a primary one filling the rest. When either
 * label would not fit (big text, narrow window) the two stack, each full width, instead of squeezing or cutting the text.
 */
@Composable
fun SideBySideOrStacked(
    secondary: @Composable () -> Unit, primary: @Composable () -> Unit, modifier: Modifier = Modifier, equal: Boolean = false,
    secondaryWidth: Dp = 136.dp, secondaryFirst: Boolean = true, // the Export sheet (.x-sheet .two): primary first, secondary 100 dp
) {
    Layout({ secondary(); primary() }, modifier) { measurables, constraints ->
        val (sec, pri) = measurables
        val w = constraints.maxWidth
        val gap = ClearSpacing.s.roundToPx()
        val sw = if (equal) (w - gap) / 2 else secondaryWidth.roundToPx() // equal: two halves (Rename / Add pages)
        // Height must be unbounded: with 0, an Icon's painter intrinsic width is scaled to 0 dp, so buttons with an icon under-reported by 24 dp.
        if (fitsSideBySide(w, sw, gap, sec.maxIntrinsicWidth(Constraints.Infinity), pri.maxIntrinsicWidth(Constraints.Infinity))) {
            val a = sec.measure(Constraints(sw, sw, 0, Constraints.Infinity))
            val b = pri.measure(Constraints(w - sw - gap, w - sw - gap, 0, Constraints.Infinity))
            val h = maxOf(a.height, b.height)
            layout(w, h) {
                if (secondaryFirst) { a.placeRelative(0, (h - a.height) / 2); b.placeRelative(sw + gap, (h - b.height) / 2) }
                else { b.placeRelative(0, (h - b.height) / 2); a.placeRelative(w - sw, (h - a.height) / 2) }
            }
        } else {
            val a = sec.measure(Constraints(w, w, 0, Constraints.Infinity))
            val b = pri.measure(Constraints(w, w, 0, Constraints.Infinity))
            layout(w, a.height + gap + b.height) {
                if (secondaryFirst) { a.placeRelative(0, 0); b.placeRelative(0, a.height + gap) } else { b.placeRelative(0, 0); a.placeRelative(0, b.height + gap) }
            }
        }
    }
}
