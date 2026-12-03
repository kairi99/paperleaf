// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.text

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ocr.OcrLanguageSetting
import io.github.kairi99.scanner.ocr.OcrLanguageSheet
import io.github.kairi99.scanner.ocr.OcrLanguages
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.over
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val COPIED_MS = 3000L

/** The language row's text: "English + Spanish", "English" or "Spanish" (mockup .lang). */
@Composable
private fun languagesText(langs: String) = stringResource(
    when (OcrLanguages.normalise(langs)) { "eng" -> R.string.ocr_language_english; "spa" -> R.string.ocr_language_spanish; else -> R.string.copy_languages_both },
)

/**
 * Copy text (mockup screen 9): header, language row, the scan's recognised text in a selectable card, the hint and Copy all.
 * Pages show as they are read; a language change starts the reading again (cached pages are instant).
 */
@Composable
fun CopyTextScreen(vm: CopyTextViewModel, setting: OcrLanguageSetting, onBack: () -> Unit) {
    val c = Clear.colors
    val langs = setting.value
    LaunchedEffect(langs) { vm.load(langs) }
    var sheet by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.doc_copy_text)
    val langLabel = languagesText(langs)
    val langA11y = stringResource(R.string.copy_languages_label, langLabel)
    Box(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            // .hdr: Back, centred title
            Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack)
                ClearText(title, Modifier.weight(1f).padding(end = 48.dp).semantics { heading() }, style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2)
            }
            // .lang: 48 dp field, radius 14, accent globe, 15 sp medium text, chevron
            Row(
                Modifier.padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.xs).fillMaxWidth().heightIn(min = 48.dp).clip(ClearShapes.Field)
                    .background(c.field.over(c.background)).clickable(role = Role.Button) { sheet = true }.semantics(mergeDescendants = true) { contentDescription = langA11y }
                    .padding(horizontal = ClearSpacing.l),
                horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s), verticalAlignment = Alignment.CenterVertically,
            ) {
                ClearIcon(ClearIcons.Globe, null, Modifier, IconRole.Accent)
                ClearText(langLabel, Modifier.weight(1f), style = Clear.type.subhead.copy(fontWeight = FontWeight.Medium))
                ClearIcon(ClearIcons.Chevron, null, Modifier, IconRole.Tertiary)
            }
            // .txt.grp: card, radius 20, padding 16, 14/21 text
            Column(
                Modifier.weight(1f).padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s).fillMaxWidth().clip(ClearShapes.Card).background(c.card)
                    .border(1.dp, c.cardRing, ClearShapes.Card).verticalScroll(rememberScrollState()).padding(ClearSpacing.l),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!vm.finished) {
                    Row(horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                        LoadingRing(announce = vm.total == 0)
                        if (vm.total > 0) {
                            ClearText(
                                stringResource(R.string.copy_recognising, vm.current, vm.total), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = Clear.type.footnote, role = TextRole.Secondary,
                            )
                        }
                    }
                }
                if (vm.noText) ClearText(stringResource(R.string.copy_none), style = Clear.type.subhead, role = TextRole.Secondary)
                val body = Clear.type.subhead.copy(fontSize = 14.sp, lineHeight = 21.sp)
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        vm.results.forEachIndexed { i, r ->
                            if (r is PageResult.Done && r.text.isEmpty() || r is PageResult.Waiting) return@forEachIndexed
                            // The label is not part of the text: it can't be selected or copied.
                            DisableSelection { ClearText(stringResource(R.string.copy_page_label, i + 1), style = Clear.type.caption.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Secondary) }
                            when (r) {
                                is PageResult.Done -> ClearText(r.text, style = body)
                                else -> DisableSelection { ClearText(stringResource(R.string.copy_page_failed, i + 1), style = body, role = TextRole.Secondary) }
                            }
                        }
                    }
                }
            }
            // .hint.l (13 sp, text 2) above the bar; .h-bar.one with the primary button
            ClearText(
                stringResource(R.string.copy_hint), Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s),
                style = Clear.type.footnote, role = TextRole.Secondary, textAlign = TextAlign.Center,
            )
            PrimaryButton(
                stringResource(R.string.copy_all),
                {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(title, vm.allText())))
                        copied = true
                    }
                },
                Modifier.padding(start = ClearSpacing.l, end = ClearSpacing.l, bottom = 24.dp).fillMaxWidth(), enabled = vm.canCopy, icon = ClearIcons.Copy,
            )
        }
        if (copied) {
            LaunchedEffect(Unit) { delay(COPIED_MS); copied = false }
            StatusPill(stringResource(R.string.copy_copied), Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp), ClearIcons.Check)
        }
    }
    if (sheet) OcrLanguageSheet(setting, onDismiss = { sheet = false })
}
