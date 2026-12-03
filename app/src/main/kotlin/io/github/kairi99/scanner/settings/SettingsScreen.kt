// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.em
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.kairi99.scanner.ocr.OcrLanguageSetting
import io.github.kairi99.scanner.ocr.OcrLanguageSheet
import io.github.kairi99.scanner.ocr.ocrLanguagesSummary
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import io.github.kairi99.scanner.ui.theme.ClearColors
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.camera.AutoCaptureSetting
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.GroupedList
import io.github.kairi99.scanner.ui.components.GroupedListRow
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.TextRole

/**
 * Settings (mockup screen 11): Appearance, Scanning (Auto-capture and Text recognition languages), About and the two footer
 * lines. Auto-capture reads and writes the same setting as the camera's Auto/Manual switch.
 */
@Composable
fun SettingsScreen(
    theme: ThemeChoice, onTheme: (ThemeChoice) -> Unit, autoCapture: AutoCaptureSetting, ocrLanguages: OcrLanguageSetting,
    onSignatures: () -> Unit, onLicences: () -> Unit, onBack: () -> Unit,
) {
    var auto by remember { mutableStateOf(autoCapture.get()) }
    var languagesOpen by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Clear.colors.background).safeDrawingPadding()) {
        Header(stringResource(R.string.action_settings), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = ClearSpacing.l),
            verticalArrangement = Arrangement.Top,
        ) {
            SectionTitle(R.string.settings_appearance)
            GroupedList(Modifier.selectableGroup()) {
                ThemeRow(ClearIcons.Phone, R.string.settings_theme_system, theme == ThemeChoice.SYSTEM, false) { onTheme(ThemeChoice.SYSTEM) }
                ThemeRow(ClearIcons.Sun, R.string.settings_theme_light, theme == ThemeChoice.LIGHT, true) { onTheme(ThemeChoice.LIGHT) }
                ThemeRow(ClearIcons.Moon, R.string.settings_theme_dark, theme == ThemeChoice.DARK, true) { onTheme(ThemeChoice.DARK) }
            }
            SectionTitle(R.string.settings_scanning)
            GroupedList {
                SwitchRow(stringResource(R.string.settings_auto_capture), stringResource(R.string.settings_auto_capture_hint), auto) {
                    auto = it
                    autoCapture.set(it)
                }
                GroupedListRow(
                    stringResource(R.string.settings_ocr_languages), { languagesOpen = true },
                    subtitle = stringResource(ocrLanguagesSummary(ocrLanguages.value)), showDivider = true,
                )
            }
            GroupedList(Modifier.padding(top = ClearSpacing.l)) {
                GroupedListRow(stringResource(R.string.signatures_title), onSignatures, subtitle = stringResource(R.string.signatures_settings_hint))
            }
            SectionTitle(R.string.settings_about)
            GroupedList { GroupedListRow(stringResource(R.string.settings_licences), onLicences) }
            ClearText(
                stringResource(R.string.settings_footer_private), Modifier.fillMaxWidth().padding(top = ClearSpacing.m),
                style = Clear.type.footnote, role = TextRole.Secondary, textAlign = TextAlign.Center,
            )
            ClearText(
                stringResource(R.string.settings_footer_uninstall), Modifier.fillMaxWidth().padding(bottom = ClearSpacing.l),
                style = Clear.type.footnote, role = TextRole.Secondary, textAlign = TextAlign.Center,
            )
        }
    }
    if (languagesOpen) OcrLanguageSheet(ocrLanguages, onDismiss = { languagesOpen = false })
}

@Composable
internal fun Header(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
        IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack)
        ClearText(
            title, Modifier.weight(1f).padding(end = 48.dp).semantics { heading() },
            style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2,
        )
    }
}

/** Mockup h6: 13 sp semibold, secondary text, upper case by styling (the string stays as written, so TalkBack reads it normally). */
@Composable
private fun SectionTitle(id: Int) {
    val text = stringResource(id)
    ClearText(
        text.uppercase(LocalConfiguration.current.locales[0]),
        Modifier.padding(start = ClearSpacing.xs, top = ClearSpacing.l, bottom = ClearSpacing.s).semantics { heading(); contentDescription = text },
        style = Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.02.em), role = TextRole.Secondary,
    )
}

/** The whole row is the switch (Switch role, 72 dp tall); TalkBack announces its on/off state with the title and subtitle. */
@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Clear.colors
    val p = SwitchPalette(c)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ClearText(title, style = Clear.type.body.copy(fontWeight = FontWeight.SemiBold))
            ClearText(subtitle, style = Clear.type.footnote, role = TextRole.Secondary)
        }
        // Mockup .sw: 52x32 filled track, 24 dp round thumb, no outline. Row semantics carry the Switch role and state.
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(if (checked) p.checkedTrack else p.uncheckedTrack)) {
            Box(Modifier.offset(if (checked) 24.dp else 4.dp, 4.dp).size(24.dp).clip(CircleShape).background(if (checked) p.checkedThumb else p.uncheckedThumb))
        }
    }
}

/** The Auto-capture switch's colours, from theme tokens only; ContrastTest checks each pair reaches 3:1. */
internal class SwitchPalette(c: ClearColors) {
    val checkedTrack = c.accentFill
    val checkedThumb = c.text(TextRole.OnAccent)
    val uncheckedTrack = c.edge
    val uncheckedThumb = c.text(TextRole.OnAccent)
    val uncheckedBorder = uncheckedTrack // no outline any more: the track itself must reach 3:1 on the card
}

/** A mockup Appearance row (.ap): icon, label, trailing radio mark; the chosen row has the selection tint, bold accent label and filled mark. */
@Composable
private fun ThemeRow(icon: ImageVector, label: Int, selected: Boolean, divider: Boolean, onClick: () -> Unit) {
    val c = Clear.colors
    Column(Modifier.fillMaxWidth()) {
        if (divider) Box(Modifier.padding(start = 56.dp).fillMaxWidth().heightIn(min = 1.dp).background(c.separator))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (selected) c.selectionTint else Color.Transparent)
                .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = ClearSpacing.l),
            horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
        ) {
            ClearIcon(icon, null, role = if (selected) IconRole.Accent else IconRole.Secondary)
            ClearText(
                stringResource(label), Modifier.weight(1f),
                style = if (selected) Clear.type.body.copy(fontWeight = FontWeight.Bold) else Clear.type.body,
                role = if (selected) TextRole.Accent else TextRole.Primary,
            )
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(if (selected) c.accentFill else Color.Transparent)
                    .border(2.dp, if (selected) c.accentFill else c.edge, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (selected) ClearIcon(ClearIcons.Check, null, Modifier.size(14.dp), IconRole.OnAccent) }
        }
    }
}
