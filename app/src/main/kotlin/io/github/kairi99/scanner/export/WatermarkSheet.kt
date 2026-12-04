// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.roundToInt
import androidx.core.graphics.withScale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.settings.SwitchPalette
import io.github.kairi99.scanner.ui.components.SheetBars
import io.github.kairi99.scanner.ui.components.GroupedListRow
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SegmentedControl
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.Inter
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.over

/** Inter semibold, resolved through Compose's font loader (the same variable font the screens use). */
fun interSemibold(context: Context): Typeface =
    createFontFamilyResolver(context).resolve(Inter, FontWeight.SemiBold).value as? Typeface ?: Typeface.DEFAULT_BOLD

/** The Export sheet's row: "Watermark" with "Off" or the text (cut off with an ellipsis). */
@Composable
fun WatermarkRow(spec: WatermarkSpec?, onClick: () -> Unit, modifier: Modifier = Modifier) =
    GroupedListRow(stringResource(R.string.wm_title), onClick, modifier, subtitle = spec?.text ?: stringResource(R.string.wm_off))

/**
 * The watermark sheet. It starts from the saved text, position and strength, with the switch on only when [initial] is set.
 * [loadPreview] gives the current page's thumbnail (null when it can't be made). Done saves the text, position and strength
 * and returns the spec, or null when the switch is off.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatermarkSheet(
    initial: WatermarkSpec?, settings: WatermarkSettings, typeface: Typeface, loadPreview: suspend () -> Bitmap?,
    onDone: (WatermarkSpec?) -> Unit, onDismiss: () -> Unit,
) {
    var draft by remember {
        mutableStateOf(initial?.let { WatermarkDraft(it.text, it.position, it.strength, on = true) } ?: settings.load())
    }
    val base by produceState<Bitmap?>(null, loadPreview) { value = try { loadPreview() } catch (e: Exception) { null } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = ClearShapes.Sheet, containerColor = Clear.colors.sheet) {
        SheetBars()
        Column(
            Modifier.fillMaxWidth().fullHeightAtLargeText().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = ClearSpacing.xl).padding(bottom = ClearSpacing.l),
            verticalArrangement = Arrangement.spacedBy(ClearSpacing.l),
        ) {
            ClearText(stringResource(R.string.wm_title), Modifier.semantics { heading() }, style = Clear.type.headline)
            Preview(base, draft, typeface)
            WatermarkSwitch(draft.on, draft.canTurnOn) { draft = draft.withOn(it) }
            TextInput(draft.text) { draft = draft.withText(it) }
            Label(R.string.wm_position)
            val positions = WatermarkPosition.entries
            SegmentedControl(
                listOf(stringResource(R.string.wm_diagonal), stringResource(R.string.wm_bottom_right)),
                positions.indexOf(draft.position), { draft = draft.copy(position = positions[it]) },
            )
            Label(R.string.wm_strength)
            val strengths = WatermarkStrength.entries
            SegmentedControl(
                listOf(stringResource(R.string.wm_light), stringResource(R.string.wm_medium)),
                strengths.indexOf(draft.strength), { draft = draft.copy(strength = strengths[it]) },
            )
            PrimaryButton(stringResource(R.string.action_done), { settings.save(draft); onDone(draft.spec()) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Label(res: Int) = ClearText(
    stringResource(res), Modifier.semantics { heading() },
    style = Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Secondary,
)

// The thumbnail with the watermark drawn on top at draw time by the same code and layout as the export (the layout only depends
// on the page's proportions). Nothing is copied or cached, so it always follows the sheet's current text, position, strength and switch.
@Composable
private fun Preview(base: Bitmap?, draft: WatermarkDraft, typeface: Typeface) {
    val description = stringResource(R.string.wm_preview)
    Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp), contentAlignment = Alignment.Center) {
        if (base == null) {
            LoadingRing()
            return@Box
        }
        val spec = draft.spec()
        val image = remember(base) { base.asImageBitmap() }
        Box(
            Modifier.heightIn(max = 240.dp).aspectRatio(base.width.toFloat() / base.height.coerceAtLeast(1), matchHeightConstraintsFirst = true)
                .semantics { contentDescription = description }
                .drawBehind {
                    drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    if (spec != null) drawIntoCanvas { c ->
                        c.nativeCanvas.withScale(size.width / base.width, size.height / base.height) {
                            drawWatermark(this, base.width, base.height, spec, typeface)
                        }
                    }
                },
        )
    }
}

@Composable
private fun WatermarkSwitch(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val p = SwitchPalette(Clear.colors)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).alpha(if (enabled) 1f else 0.4f).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ClearText(stringResource(R.string.wm_add), style = Clear.type.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
            if (!enabled) ClearText(stringResource(R.string.wm_type_first), style = Clear.type.footnote, role = TextRole.Secondary, maxLines = 2)
        }
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(if (checked) p.checkedTrack else p.uncheckedTrack)) {
            Box(Modifier.offset(if (checked) 24.dp else 4.dp, 4.dp).size(24.dp).clip(CircleShape).background(if (checked) p.checkedThumb else p.uncheckedThumb))
        }
    }
}

@Composable
private fun TextInput(text: String, onChange: (String) -> Unit) {
    val c = Clear.colors
    val label = stringResource(R.string.wm_text_label)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ClearShapes.Field).background(c.field.over(c.sheet)).padding(start = ClearSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = ClearSpacing.s), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                text, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
                decorationBox = { inner -> if (text.isEmpty()) ClearText(label, role = TextRole.Secondary); inner() },
                textStyle = Clear.type.body.copy(color = c.text(TextRole.Primary)), singleLine = true,
                cursorBrush = SolidColor(c.icon(io.github.kairi99.scanner.ui.theme.IconRole.Accent)), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        }
        ClearText("${text.length}/$MAX_WATERMARK_TEXT", Modifier.padding(horizontal = ClearSpacing.l), style = Clear.type.caption, role = TextRole.Secondary)
    }
}
