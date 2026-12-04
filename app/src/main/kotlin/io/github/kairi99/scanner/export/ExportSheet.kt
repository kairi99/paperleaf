// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.document.limitName
import io.github.kairi99.scanner.settings.SwitchPalette
import io.github.kairi99.scanner.nav.WordAction
import io.github.kairi99.scanner.ui.components.SheetBars
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.GroupedList
import io.github.kairi99.scanner.ui.components.GroupedListRow
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SideBySideOrStacked
import io.github.kairi99.scanner.ui.components.TertiaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.over

/** From this font scale up the sheets are about screen-tall anyway; a content-sized one lost its place on screen when its content changed (seen at 2.0). */
private const val LARGE_TEXT_SCALE = 1.3f

/** Full-height sheet content at large text, so the sheet's height never depends on content that changes while it is open (the content scrolls inside). */
@Composable
internal fun Modifier.fullHeightAtLargeText(): Modifier = if (LocalDensity.current.fontScale >= LARGE_TEXT_SCALE) fillMaxHeight() else this

/**
 * The Export sheet (mockup screen 7): file name with its extension, PDF, Word and Image tiles, the Searchable
 * text switch (PDF only), the Word watermark note, the Watermark row, and Save to phone and Share. While the export runs the same sheet shows progress with
 * Cancel; when OCR failed it asks to continue; after a save it says Saved with Share. [loadPreview] is the first page's thumbnail
 * for the watermark sheet. Closing the sheet cancels a running export and starts the next one fresh.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    vm: ExportViewModel, settings: WatermarkSettings, typeface: Typeface, loadPreview: suspend () -> Bitmap?,
    onWord: (WordAction) -> Unit, wordChecked: WordAction?, onWordHandled: () -> Unit, onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.shareRequest) {
        val req = vm.shareRequest ?: return@LaunchedEffect
        try { context.startActivity(shareIntent(context, req.files, req.mime)) } catch (_: ActivityNotFoundException) { }
        vm.shareHandled()
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.PDF.mime)) { vm.onPicked(it?.toString()) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.IMAGE.mime)) { vm.onPicked(it?.toString()) }
    val wordPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.WORD.mime)) { vm.onPicked(it?.toString()) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { vm.onPicked(it?.toString()) }
    val save = {
        when {
            vm.needsFolder -> folderPicker.launch(null)
            vm.formats.first() == ExportFormat.PDF -> pdfPicker.launch(vm.fileName)
            vm.formats.first() == ExportFormat.WORD -> wordPicker.launch(vm.fileName)
            else -> imagePicker.launch(vm.fileName)
        }
    }
    // Back from Check Word file: Save asks for the file now, Share builds now (the name and watermark are still in [vm]).
    LaunchedEffect(wordChecked) {
        val a = wordChecked ?: return@LaunchedEffect
        onWordHandled()
        if (exportStep(vm.formats, a, true) == ExportStep.PICK_FILE) save() else vm.share()
    }
    val close = { vm.reset(); onDismiss() }
    var passwordOpen by remember { mutableStateOf(false) } // plain remember on purpose: nothing typed here may survive in saved state
    var watermarkOpen by rememberSaveable { mutableStateOf(false) }
    // skipPartiallyExpanded: opens fully, so the buttons are never below the fold
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = close, sheetState = sheetState, shape = ClearShapes.Sheet, containerColor = Clear.colors.sheet,
        dragHandle = { Box(Modifier.padding(top = ClearSpacing.s, bottom = ClearSpacing.m).size(36.dp, 4.dp).clip(CircleShape).background(Clear.colors.edge)) },
    ) {
        SheetBars()
        Column(
            Modifier.fillMaxWidth().fullHeightAtLargeText().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = ClearSpacing.l, end = ClearSpacing.l, bottom = 28.dp),
        ) {
            val progress = vm.progress
            val asked = vm.askMissing
            val saved = vm.saved
            when {
                progress != null -> Progress(progress, vm::cancel)
                asked != null -> Ask(asked, vm::continueWithoutText, vm::dismissAsk)
                saved != null -> Saved(saved, vm::shareSaved, close)
                else -> Form(vm, { if (exportStep(vm.formats, WordAction.SAVE, false) == ExportStep.CHECK_WORD) onWord(WordAction.SAVE) else save() },
                    { if (exportStep(vm.formats, WordAction.SHARE, false) == ExportStep.CHECK_WORD) onWord(WordAction.SHARE) else vm.share() }, { watermarkOpen = true }, { passwordOpen = true })
            }
        }
    }
    if (passwordOpen) {
        PasswordSheet(
            isOn = vm.password != null,
            onDone = { p, c -> if (vm.setPassword(p, c)) passwordOpen = false },
            onTurnOff = { vm.clearPassword(); passwordOpen = false },
            onDismiss = { passwordOpen = false },
        )
    }
    if (watermarkOpen) {
        WatermarkSheet(
            vm.watermark, settings, typeface, loadPreview,
            onDone = { vm.watermark = it; watermarkOpen = false }, onDismiss = { watermarkOpen = false },
        )
    }
}

@Composable
private fun Title() = ClearText(
    stringResource(R.string.export_title), Modifier.padding(bottom = ClearSpacing.m).semantics { heading() },
    style = Clear.type.title.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), // .x-sheet h4: 20/700
)

@Composable
private fun Form(vm: ExportViewModel, onSave: () -> Unit, onShare: () -> Unit, onWatermark: () -> Unit, onPassword: () -> Unit) {
    val c = Clear.colors
    Title()
    ClearText(
        stringResource(R.string.export_file_name), Modifier.padding(bottom = ClearSpacing.xs),
        style = Clear.type.caption.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Secondary, // label: 12/600 tx2
    )
    val label = stringResource(R.string.export_file_name)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ClearShapes.Field).background(c.field.over(c.sheet))
            .border(2.dp, c.icon(IconRole.Accent), ClearShapes.Field).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            vm.name, { vm.name = limitName(it) }, Modifier.weight(1f).padding(vertical = ClearSpacing.s).semantics { contentDescription = label },
            textStyle = Clear.type.body.copy(color = c.text(TextRole.Primary)), singleLine = true,
            cursorBrush = SolidColor(c.icon(IconRole.Accent)), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )
        if (vm.formats.size == 1) ClearText("." + vm.formats.first().ext, Modifier.padding(start = ClearSpacing.s), role = TextRole.Secondary, maxLines = 1)
    }
    if (vm.formats.size > 1) {
        ClearText(
            stringResource(R.string.export_makes, makesNames(vm.formats, baseName(vm.name, vm.docName), vm.pageCount)), Modifier.padding(top = ClearSpacing.xs),
            style = Clear.type.caption, role = TextRole.Secondary,
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = ClearSpacing.l, bottom = ClearSpacing.m), horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s)) {
        FormatTile(ClearIcons.File, R.string.export_format_pdf, ExportFormat.PDF in vm.formats, Modifier.weight(1f)) { vm.toggle(ExportFormat.PDF) }
        FormatTile(ClearIcons.Word, R.string.export_format_word, ExportFormat.WORD in vm.formats, Modifier.weight(1f)) { vm.toggle(ExportFormat.WORD) }
        FormatTile(ClearIcons.Photos, R.string.export_format_image, ExportFormat.IMAGE in vm.formats, Modifier.weight(1f)) { vm.toggle(ExportFormat.IMAGE) }
    }
    if (ExportFormat.PDF in vm.formats) {
        GroupedList(Modifier.padding(bottom = ClearSpacing.m)) {
            GroupedListRow(stringResource(R.string.pw_title), onPassword, subtitle = stringResource(if (vm.password != null) R.string.pw_on else R.string.pw_off))
        }
        SearchableRow(vm.searchable) { vm.searchable = it }
    }
    GroupedList(Modifier.padding(bottom = if (showWordWatermarkNote(vm.formats, vm.watermark)) ClearSpacing.s else ClearSpacing.l)) { WatermarkRow(vm.watermark, onWatermark) }
    if (showWordWatermarkNote(vm.formats, vm.watermark)) {
        ClearText(stringResource(R.string.export_word_watermark_note), Modifier.padding(bottom = ClearSpacing.l), style = Clear.type.footnote, role = TextRole.Secondary)
    }
    // right above the buttons, where the person just tapped, so it is never scrolled out of sight
    vm.error?.let { e ->
        Column(Modifier.padding(bottom = ClearSpacing.m).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs)) {
            ClearText(stringResource(R.string.export_failed), style = Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Danger)
            if (e.cleanupFailed) ClearText(stringResource(R.string.export_cleanup_failed), style = Clear.type.footnote, role = TextRole.Danger)
        }
    }
    SideBySideOrStacked(
        { SecondaryButton(stringResource(R.string.export_share), onShare, icon = ClearIcons.Share) },
        { PrimaryButton(stringResource(R.string.export_save), onSave, icon = ClearIcons.Save) },
        Modifier.fillMaxWidth(), secondaryWidth = 100.dp, secondaryFirst = false,
    )
}

/** .fmt: 72 dp tile, 1.5 dp edge; chosen: 2 dp accent edge, selection tint, accent text and a 18 dp check badge. A checkbox, so TalkBack says on or off. */
@Composable
private fun FormatTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Clear.colors
    val shape = ClearShapes.Tile
    Box(
        modifier.heightIn(min = 72.dp).clip(shape).background(if (on) c.selectionTint.over(c.sheet) else androidx.compose.ui.graphics.Color.Transparent)
            .border(if (on) 2.dp else 1.5.dp, if (on) c.icon(IconRole.Accent) else c.edge, shape)
            .toggleable(on, role = Role.Checkbox, onValueChange = { onClick() }),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(vertical = ClearSpacing.s, horizontal = ClearSpacing.s), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs)) {
            ClearIcon(icon, null, Modifier.size(24.dp), if (on) IconRole.Accent else IconRole.Secondary)
            ClearText(stringResource(label), style = Clear.type.subhead.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), role = if (on) TextRole.Accent else TextRole.Primary, maxLines = 1)
        }
        if (on) {
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).clip(CircleShape).background(c.accentFill), contentAlignment = Alignment.Center) {
                ClearIcon(ClearIcons.Check, null, Modifier.size(14.dp), IconRole.OnAccent)
            }
        }
    }
}

/** .srow: 64 dp, 16 dp radius, 15/600 title with a 12 dp subtitle and the 52 x 32 switch. */
@Composable
private fun SearchableRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Clear.colors
    val p = SwitchPalette(c)
    Row(
        Modifier.fillMaxWidth().padding(bottom = ClearSpacing.l).heightIn(min = 64.dp).clip(ClearShapes.Tile).background(c.field.over(c.sheet))
            .toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            ClearText(stringResource(R.string.export_searchable), style = Clear.type.subhead.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
            ClearText(stringResource(R.string.export_searchable_sub), style = Clear.type.caption.copy(fontWeight = FontWeight.Normal), role = TextRole.Secondary, maxLines = 2)
        }
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(if (checked) p.checkedTrack else p.uncheckedTrack)) {
            Box(Modifier.offset(if (checked) 24.dp else 4.dp, 4.dp).size(24.dp).clip(CircleShape).background(if (checked) p.checkedThumb else p.uncheckedThumb))
        }
    }
}

@Composable
private fun Progress(p: ExportProgress, onCancel: () -> Unit) {
    Title()
    val text = stringResource(when (p.phase) { Phase.RECOGNISING -> R.string.export_recognising; Phase.WORD -> R.string.export_word_progress; else -> R.string.export_progress }, p.page.coerceAtLeast(1), p.total.coerceAtLeast(1)) +
        if (p.files > 1) stringResource(R.string.export_file_of, p.file, p.files) else ""
    Row(
        Modifier.fillMaxWidth().padding(vertical = ClearSpacing.l).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l), verticalAlignment = Alignment.CenterVertically,
    ) {
        LoadingRing()
        ClearText(text, Modifier.weight(1f))
    }
    SecondaryButton(stringResource(R.string.action_cancel), onCancel, Modifier.fillMaxWidth())
}

@Composable
private fun Ask(count: Int, onContinue: () -> Unit, onCancel: () -> Unit) {
    Title()
    ClearText(pluralStringResource(R.plurals.export_ask_missing, count, count), Modifier.padding(bottom = ClearSpacing.l).semantics { liveRegion = LiveRegionMode.Polite })
    SideBySideOrStacked(
        { SecondaryButton(stringResource(R.string.action_cancel), onCancel) },
        { PrimaryButton(stringResource(R.string.export_continue), onContinue) },
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Saved(saved: SavedExport, onShare: () -> Unit, onDone: () -> Unit) {
    val many = saved.files.size > 1
    Row(
        Modifier.fillMaxWidth().padding(bottom = ClearSpacing.l).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearIcon(ClearIcons.Check, null, role = IconRole.Accent)
        ClearText(
            if (many) stringResource(R.string.export_saved_many, saved.files.size) else stringResource(R.string.export_saved),
            style = Clear.type.title.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
        )
    }
    if (many) {
        GroupedList(Modifier.padding(bottom = ClearSpacing.l)) {
            saved.files.forEachIndexed { i, f ->
                val icon = when (f.mime) { ExportFormat.PDF.mime -> ClearIcons.File; ExportFormat.WORD.mime -> ClearIcons.Word; else -> ClearIcons.Photos }
                GroupedListRow(f.name, null, leading = { ClearIcon(icon, null, role = IconRole.Secondary) }, showDivider = i > 0, showChevron = false)
            }
        }
    }
    if (saved.passwordProtected) ClearText(stringResource(R.string.export_protected), Modifier.padding(bottom = ClearSpacing.l), style = Clear.type.footnote, role = TextRole.Secondary)
    PrimaryButton(stringResource(R.string.export_share), onShare, Modifier.fillMaxWidth(), icon = ClearIcons.Share)
    TertiaryButton(stringResource(R.string.action_done), onDone, Modifier.fillMaxWidth().padding(top = ClearSpacing.xs))
}
