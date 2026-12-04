// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ui.components.SheetBars
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.TertiaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.over

/**
 * The password sheet (mockup 16): the password and its confirmation, hidden until Show is tapped, with the warning.
 * Done stays off until both match and have at least [MIN_PASSWORD] characters. The text lives in plain `remember` state, never
 * saved state, so it is gone when the sheet closes; [onDone] gets copies the caller owns.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordSheet(isOn: Boolean, onDone: (CharArray, CharArray) -> Unit, onTurnOff: () -> Unit, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    val ok = passwordValid(first.toCharArray(), second.toCharArray())
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = ClearShapes.Sheet, containerColor = Clear.colors.sheet) {
        SheetBars()
        Column(
            Modifier.fillMaxWidth().fullHeightAtLargeText().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = ClearSpacing.xl).padding(bottom = ClearSpacing.l),
            verticalArrangement = Arrangement.spacedBy(ClearSpacing.m),
        ) {
            ClearText(stringResource(R.string.pw_title), Modifier.semantics { heading() }, style = Clear.type.headline)
            PasswordField(first, { first = it }, stringResource(R.string.pw_field), shown, trailing = {
                TertiaryButton(stringResource(if (shown) R.string.pw_hide else R.string.pw_show), { shown = !shown }, Modifier.heightIn(min = 48.dp))
            })
            PasswordField(second, { second = it }, stringResource(R.string.pw_confirm), shown)
            val hint = when {
                first.isNotEmpty() && first.length < MIN_PASSWORD -> stringResource(R.string.pw_min, MIN_PASSWORD)
                second.isNotEmpty() && first != second -> stringResource(R.string.pw_mismatch)
                else -> null
            }
            if (hint != null) ClearText(hint, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Clear.type.footnote, role = TextRole.Danger)
            Row(horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s), verticalAlignment = Alignment.Top) {
                ClearIcon(ClearIcons.Info, null, role = IconRole.Secondary)
                ClearText(stringResource(R.string.pw_warning), style = Clear.type.footnote, role = TextRole.Secondary)
            }
            PrimaryButton(stringResource(R.string.action_done), { onDone(first.toCharArray(), second.toCharArray()) }, Modifier.fillMaxWidth(), enabled = ok)
            if (isOn) TertiaryButton(stringResource(R.string.pw_turn_off), onTurnOff, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, shown: Boolean, trailing: (@Composable () -> Unit)? = null) {
    val c = Clear.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ClearShapes.Field).background(c.field.over(c.sheet)).border(1.5.dp, c.edge, ClearShapes.Field).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The hint sits beside the field, not in its decorationBox: a child node under the field makes Compose skip the field's own
        // contentDescription in the accessibility node, so TalkBack lost the label.
        Box(Modifier.weight(1f).padding(vertical = ClearSpacing.s), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) ClearText(label, Modifier.clearAndSetSemantics { }, role = TextRole.Secondary)
            BasicTextField(
                value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
                textStyle = Clear.type.body.copy(color = c.text(TextRole.Primary)), singleLine = true, cursorBrush = SolidColor(c.icon(IconRole.Accent)),
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            )
        }
        trailing?.invoke()
    }
}
