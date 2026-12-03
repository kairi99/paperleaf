// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.document

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SideBySideOrStacked
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.edit.DialogAction
import io.github.kairi99.scanner.edit.EditMessage
import io.github.kairi99.scanner.home.shortDate
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.GroupedList
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.over
import kotlinx.coroutines.delay
import java.time.ZoneId

private const val MESSAGE_MS = 6000L

/**
 * The Document page (mockup screen 10): numbered page previews, information, Rename and Add pages, with Delete in the More menu.
 * Reloads on every resume, so it is right after Edit or the camera.
 */
@Composable
fun DocumentScreen(
    vm: DocumentViewModel, preview: suspend (StoredPage, Int) -> Bitmap,
    onBack: () -> Unit, onExport: () -> Unit, onOpenPage: (String) -> Unit, onAdd: () -> Unit, onDeleted: () -> Unit, onCopyText: () -> Unit,
) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) vm.reload() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vm.deleted) { if (vm.deleted) onDeleted() }
    val c = Clear.colors
    val doc = vm.doc
    var menu by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack)
                ClearText(
                    doc?.name.orEmpty(), Modifier.weight(1f).semantics { heading() },
                    style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2,
                )
                Box {
                    IconButton48(ClearIcons.More, stringResource(R.string.action_more_options), { menu = true }, enabled = doc != null)
                    DropdownMenu(
                        menu, { menu = false }, Modifier.width(192.dp), shape = RoundedCornerShape(16.dp), containerColor = c.sheet,
                        tonalElevation = 0.dp, shadowElevation = 12.dp, border = BorderStroke(1.dp, c.separator),
                    ) {
                        DropdownMenuItem(
                            text = { ClearText(stringResource(R.string.doc_copy_text), style = Clear.type.subhead.copy(fontWeight = FontWeight.Medium)) },
                            leadingIcon = { ClearIcon(ClearIcons.Copy, null, role = IconRole.Secondary) },
                            onClick = { menu = false; onCopyText() },
                        )
                        DropdownMenuItem(
                            text = { ClearText(stringResource(R.string.action_delete), style = Clear.type.subhead.copy(fontWeight = FontWeight.Medium), role = TextRole.Danger) },
                            leadingIcon = { ClearIcon(ClearIcons.Trash, null, role = IconRole.Danger) },
                            onClick = { menu = false; vm.askDelete() },
                        )
                    }
                }
            }
            if (doc != null) {
                val locale = LocalConfiguration.current.locales[0]
                val scanned = remember(doc.createdAt, locale) { shortDate(doc.createdAt, System.currentTimeMillis(), locale, ZoneId.systemDefault()) }
                LazyVerticalGrid(
                    GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(horizontal = ClearSpacing.l),
                    horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s), verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs),
                ) {
                    itemsIndexed(doc.pages, key = { _, p -> p.id }) { i, page -> PageThumb(i + 1, page, preview) { onOpenPage(page.id) } }
                    item(span = { GridItemSpan(maxLineSpan) }, key = "info") {
                        GroupedList(Modifier.padding(top = ClearSpacing.l)) {
                            InfoRow(stringResource(R.string.doc_info_name), doc.name, false)
                            InfoRow(stringResource(R.string.doc_info_scanned), scanned, true)
                            InfoRow(stringResource(R.string.doc_info_pages), pluralStringResource(R.plurals.home_pages, doc.pages.size, doc.pages.size), true)
                        }
                    }
                }
            } else Box(Modifier.weight(1f))
            // Fixed under the list; scrolls only if 200% text makes it taller than 45% of the screen.
            Column(
                Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.45f).verticalScroll(rememberScrollState()).padding(ClearSpacing.l),
                verticalArrangement = Arrangement.spacedBy(ClearSpacing.s),
            ) {
                SideBySideOrStacked(
                    { SecondaryButton(stringResource(R.string.doc_rename), vm::askRename, icon = ClearIcons.Pencil) },
                    { SecondaryButton(stringResource(R.string.doc_add_pages), onAdd, icon = ClearIcons.Plus) },
                    Modifier.fillMaxWidth(), equal = true,
                )
                PrimaryButton(stringResource(R.string.action_export), onExport, Modifier.fillMaxWidth(), icon = ClearIcons.Export)
            }
        }
        vm.message?.let { msg ->
            LaunchedEffect(msg) { delay(MESSAGE_MS); vm.dismissMessage() }
            StatusPill(
                stringResource(if (msg == EditMessage.StorageFull) R.string.camera_error_storage_full else R.string.camera_error_save_failed),
                Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp, start = ClearSpacing.l, end = ClearSpacing.l),
            )
        }
    }
    if (vm.askRename && doc != null) RenameDialog(doc.name, vm::rename, vm::dismissRename)
    if (vm.askDelete) {
        AlertDialog(
            onDismissRequest = vm::dismissDelete, containerColor = c.sheet,
            title = { ClearText(stringResource(R.string.pages_delete_scan_title), style = Clear.type.title) },
            text = { ClearText(stringResource(R.string.doc_delete_message), role = TextRole.Secondary) },
            confirmButton = { DialogAction(R.string.action_delete, TextRole.Danger, vm::confirmDelete) },
            dismissButton = { DialogAction(R.string.action_cancel, TextRole.Accent, vm::dismissDelete) },
        )
    }
}

/** One line: key left (secondary 14 sp), value right (15 sp medium), cut with an ellipsis. At large text a row may take two lines. */
@Composable
private fun InfoRow(key: String, value: String, divider: Boolean) {
    val lines = if (LocalDensity.current.fontScale > 1.3f) 2 else 1
    Column(Modifier.fillMaxWidth()) {
        if (divider) Box(Modifier.padding(start = ClearSpacing.l).fillMaxWidth().heightIn(min = 1.dp).background(Clear.colors.separator))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = ClearSpacing.l).semantics(mergeDescendants = true) { },
            horizontalArrangement = Arrangement.spacedBy(ClearSpacing.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            ClearText(key, style = Clear.type.footnote.copy(fontSize = 14.sp), role = TextRole.Secondary, maxLines = lines)
            ClearText(value, Modifier.weight(1f), style = Clear.type.subhead.copy(fontWeight = FontWeight.Medium), textAlign = TextAlign.End, maxLines = lines)
        }
    }
}

/** A page picture (never recoloured); the renderer limits how many are made at once. */
@Composable
private fun PageThumb(number: Int, page: StoredPage, preview: suspend (StoredPage, Int) -> Bitmap, onClick: () -> Unit) {
    var loading by remember(page) { mutableStateOf(true) }
    val bitmap = produceState<ImageBitmap?>(null, page) {
        value = try { preview(page, 256).asImageBitmap() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } finally { loading = false }
    }.value
    val label = stringResource(R.string.pages_page_label, number)
    Column(
        Modifier.clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs),
    ) {
        Box(Modifier.size(84.dp, 119.dp).shadow(1.dp).background(Color.White).border(1.dp, Clear.colors.separator)) { // mockup .dth .pp, page never recoloured
            if (bitmap != null) Image(BitmapPainter(bitmap), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (loading) LoadingRing(Modifier.align(Alignment.Center))
        }
        ClearText(number.toString(), Modifier.clearAndSetSemantics { }, style = Clear.type.caption.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Secondary, maxLines = 1)
    }
}

/** Clear-style rename dialog: prefilled with the name selected, Save only for a non-blank name, at most [NAME_MAX] characters. */
@Composable
private fun RenameDialog(current: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val c = Clear.colors
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val save = { if (canSaveName(value.text)) onSave(value.text.trim()) }
    AlertDialog(
        onDismissRequest = onCancel, containerColor = c.sheet,
        title = { ClearText(stringResource(R.string.doc_rename_title), style = Clear.type.title) },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ClearShapes.Field).background(c.field.over(c.sheet)).padding(horizontal = ClearSpacing.l), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value, { value = it.copy(text = limitName(it.text)) },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = Clear.type.body.copy(color = c.text(TextRole.Primary)), singleLine = true,
                    cursorBrush = SolidColor(c.icon(IconRole.Accent)),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
                )
            }
        },
        confirmButton = { DialogAction(R.string.action_save, TextRole.Accent, { save() }, enabled = canSaveName(value.text)) },
        dismissButton = { DialogAction(R.string.action_cancel, TextRole.Accent, onCancel) },
    )
}
