// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.over

/** The "Search by name" field of mockup screen 1, with a clear button once there is text. */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = Clear.colors
    val hint = stringResource(R.string.home_search_hint)
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ClearShapes.Field).background(c.field.over(c.background)).padding(start = ClearSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearIcon(ClearIcons.Search, null, role = IconRole.Secondary)
        Box(Modifier.weight(1f).padding(horizontal = ClearSpacing.s), contentAlignment = Alignment.CenterStart) {
            // hint beside the field, not in its decorationBox: a child node there makes Compose drop the field's contentDescription
            if (query.isEmpty()) ClearText(hint, Modifier.clearAndSetSemantics { }, role = TextRole.Secondary)
            BasicTextField(
                query, onChange, Modifier.fillMaxWidth().semantics { contentDescription = hint },
                textStyle = Clear.type.body.copy(color = c.text(TextRole.Primary)), singleLine = true,
                cursorBrush = SolidColor(c.icon(IconRole.Accent)), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        if (query.isNotEmpty()) IconButton48(ClearIcons.Close, stringResource(R.string.home_search_clear), { onChange("") }, role = IconRole.Secondary)
        else Box(Modifier.padding(end = 4.dp))
    }
}
