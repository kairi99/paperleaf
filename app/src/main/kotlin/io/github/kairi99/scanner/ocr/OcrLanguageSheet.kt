// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ocr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole

/** The text shown for a language set, on the Settings row and Copy text's language row. */
fun ocrLanguagesSummary(langs: String): Int = when (OcrLanguages.normalise(langs)) {
    "eng" -> R.string.ocr_language_english
    "spa" -> R.string.ocr_language_spanish
    else -> R.string.ocr_languages_both
}

/**
 * English and Spanish checkboxes in a bottom sheet. The last checked one is disabled, with a note saying why. Shared by
 * Settings and Copy text: both change the same [setting].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrLanguageSheet(setting: OcrLanguageSetting, onDismiss: () -> Unit) {
    val current = setting.value
    ModalBottomSheet(onDismissRequest = onDismiss, shape = ClearShapes.Sheet, containerColor = Clear.colors.sheet) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = ClearSpacing.l)) {
            ClearText(
                stringResource(R.string.ocr_languages_sheet_title), Modifier.padding(horizontal = ClearSpacing.xl, vertical = ClearSpacing.s).semantics { heading() },
                style = Clear.type.headline,
            )
            for ((code, label) in listOf("eng" to R.string.ocr_language_english, "spa" to R.string.ocr_language_spanish)) {
                val checked = current == OcrLanguages.BOTH || current == code
                LanguageRow(stringResource(label), checked, enabled = !checked || OcrLanguages.canUncheck(current)) { setting.toggle(code) }
            }
            if (!OcrLanguages.canUncheck(current)) {
                ClearText(
                    stringResource(R.string.ocr_language_keep_one), Modifier.padding(horizontal = ClearSpacing.xl, vertical = ClearSpacing.s),
                    style = Clear.type.footnote, role = TextRole.Secondary,
                )
            }
        }
    }
}

@Composable
private fun LanguageRow(label: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val c = Clear.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, enabled, Role.Checkbox) { onToggle() }.padding(horizontal = ClearSpacing.xl),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearText(label, Modifier.weight(1f), role = if (enabled) TextRole.Primary else TextRole.Secondary)
        val box = RoundedCornerShape(6.dp)
        Box(
            Modifier.size(24.dp).clip(box).background(if (checked) c.accentFill else Color.Transparent).border(2.dp, if (checked) c.accentFill else c.edge, box),
            contentAlignment = Alignment.Center,
        ) { if (checked) ClearIcon(ClearIcons.Check, null, Modifier.size(14.dp), IconRole.OnAccent) }
    }
}
