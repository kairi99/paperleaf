// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.render.PageUnavailableException
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SideBySideOrStacked
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import kotlinx.coroutines.delay

private const val THUMB_PX = 256
private const val MESSAGE_MS = 6000L

/**
 * Pages (mockup screen 6): a grid of page thumbnails. Touch and hold a page, then drag it to reorder; the More button
 * and TalkBack's actions do the same without dragging. Thumbnails are scan pixels and are never recoloured.
 * Dragging only changes what is shown here; the drop makes the one save ([PagesViewModel.move]).
 */
@Composable
fun PagesScreen(
    vm: PagesViewModel, preview: suspend (StoredPage, Int) -> Bitmap,
    onBack: () -> Unit, onAdd: () -> Unit, onScanDeleted: () -> Unit,
) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) vm.reload() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vm.scanDeleted) { if (vm.scanDeleted) onScanDeleted() }
    val c = Clear.colors
    var moreFor by rememberSaveable { mutableStateOf<String?>(null) }

    BoxWithConstraints(Modifier.fillMaxSize().background(c.background).statusBarsPadding()) {
        val landscape = maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.Top) {
                IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack)
                Column(Modifier.weight(1f).padding(end = 48.dp, top = ClearSpacing.s, bottom = ClearSpacing.s), horizontalAlignment = Alignment.CenterHorizontally) {
                    ClearText(stringResource(R.string.pages_title), Modifier.semantics { heading() }, style = Clear.type.headline, textAlign = TextAlign.Center)
                    ClearText(stringResource(R.string.pages_hint), style = Clear.type.footnote, role = TextRole.Secondary, textAlign = TextAlign.Center)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                PageGrid(vm, preview, if (landscape) 4 else 2, { moreFor = it })
                vm.message?.let { msg ->
                    LaunchedEffect(msg) { delay(MESSAGE_MS); vm.dismissMessage() }
                    StatusPill(
                        stringResource(if (msg == EditMessage.StorageFull) R.string.camera_error_storage_full else R.string.camera_error_save_failed),
                        Modifier.align(Alignment.BottomCenter).padding(ClearSpacing.l),
                    )
                }
            }
            if (vm.canUndo) UndoBar(vm::undo)
            val add = stringResource(R.string.pages_add)
            val done = stringResource(R.string.action_done)
            SideBySideOrStacked(
                { SecondaryButton(add, onAdd, icon = ClearIcons.Plus) }, { PrimaryButton(done, onBack) },
                Modifier.fillMaxWidth().navigationBarsPadding().padding(ClearSpacing.l),
            )
        }
    }

    val pages = vm.pages
    val at = pages.indexOfFirst { it.id == moreFor }
    if (at >= 0) MoreSheet(
        canEarlier = canMoveEarlier(pages, at), canLater = canMoveLater(pages, at),
        onEarlier = { moreFor = null; vm.move(pages[at].id, at - 1) },
        onLater = { moreFor = null; vm.move(pages[at].id, at + 1) },
        onDelete = { moreFor = null; vm.delete(pages[at].id) },
        onDismiss = { moreFor = null },
    ) else if (moreFor != null) moreFor = null // the page went away (deleted)

    if (vm.askDeleteScan) DeleteScanDialog(onDelete = vm::confirmDeleteScan, onCancel = vm::dismissDeleteScan)
}

@Composable
private fun PageGrid(vm: PagesViewModel, preview: suspend (StoredPage, Int) -> Bitmap, columns: Int, onMore: (String) -> Unit) {
    val grid = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    var dragOrder by remember { mutableStateOf<List<StoredPage>?>(null) } // only this screen's order, while a page is lifted
    var dragId by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) } // where in the tile it was lifted

    fun itemAt(p: Offset, skip: String? = null): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.firstOrNull {
        it.key != skip && p.x >= it.offset.x && p.x < it.offset.x + it.size.width && p.y >= it.offset.y && p.y < it.offset.y + it.size.height
    }
    fun end(save: Boolean) {
        val id = dragId; val order = dragOrder
        if (save && id != null && order != null) vm.move(id, order.indexOfFirst { it.id == id }) // the one save, a no-op if it did not move
        dragId = null; dragOrder = null
    }

    val shown = dragOrder ?: vm.pages
    // shortcut: no edge auto-scroll while dragging; for a long scan use Move earlier or Move later
    LazyVerticalGrid(
        GridCells.Fixed(columns), Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGesturesAfterLongPress(
                onDragStart = { start ->
                    val item = itemAt(start)
                    if (item != null) {
                        dragId = item.key as String; dragOrder = vm.pages; finger = start
                        grab = start - Offset(item.offset.x.toFloat(), item.offset.y.toFloat())
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
                onDrag = { change, amount ->
                    val id = dragId; val order = dragOrder
                    if (id != null && order != null) {
                        change.consume(); finger += amount
                        val target = itemAt(finger, skip = id)
                        if (target != null) {
                            val to = order.indexOfFirst { it.id == target.key }
                            val from = order.indexOfFirst { it.id == id }
                            if (to >= 0 && from >= 0 && to != from) dragOrder = order.toMutableList().apply { add(to, removeAt(from)) }
                        }
                    }
                },
                onDragEnd = { end(true) },
                onDragCancel = { end(false) },
            )
        },
        grid, contentPadding = PaddingValues(ClearSpacing.l),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s), verticalArrangement = Arrangement.spacedBy(ClearSpacing.s),
    ) {
        itemsIndexedPages(shown, vm, preview, onMore, grid, { dragId }, { finger - grab })
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.itemsIndexedPages(
    pages: List<StoredPage>, vm: PagesViewModel, preview: suspend (StoredPage, Int) -> Bitmap, onMore: (String) -> Unit,
    grid: androidx.compose.foundation.lazy.grid.LazyGridState, dragId: () -> String?, liftedTopLeft: () -> Offset,
) {
    items(pages.size, key = { pages[it].id }) { i ->
        val page = pages[i]
        val lifted = dragId() == page.id
        Tile(
            page, i, pages, preview, vm, onMore,
            if (lifted) Modifier.zIndex(1f).graphicsLayer {
                val at = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == page.id }?.offset ?: IntOffset.Zero
                translationX = liftedTopLeft().x - at.x; translationY = liftedTopLeft().y - at.y; scaleX = 1.05f; scaleY = 1.05f
            } else Modifier,
            animate = !lifted,
            gridScope = this,
        )
    }
}

@Composable
private fun Tile(
    page: StoredPage, index: Int, pages: List<StoredPage>, preview: suspend (StoredPage, Int) -> Bitmap, vm: PagesViewModel,
    onMore: (String) -> Unit, modifier: Modifier, animate: Boolean, gridScope: androidx.compose.foundation.lazy.grid.LazyGridItemScope,
) {
    val label = stringResource(R.string.pages_page_label, index + 1)
    val earlier = stringResource(R.string.pages_move_earlier)
    val later = stringResource(R.string.pages_move_later)
    val delete = stringResource(R.string.pages_delete)
    var thumb by remember(page.id) { mutableStateOf<ImageBitmap?>(null) } // the old picture stays until the new one is ready
    var loading by remember(page.id) { mutableStateOf(true) }
    LaunchedEffect(page) {
        loading = true
        try { thumb = preview(page, THUMB_PX).asImageBitmap() } catch (e: PageUnavailableException) { thumb = null } finally { loading = false }
    }
    with(gridScope) {
        Column(modifier.then(if (animate) Modifier.animateItem() else Modifier)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.707f).shadow(4.dp, RoundedCornerShape(4.dp)).background(Color.White)
                    .border(1.dp, Clear.colors.edge, RoundedCornerShape(4.dp))
                    .semantics(mergeDescendants = true) {
                        contentDescription = label
                        // TalkBack users can't drag, so the same changes are offered as actions
                        customActions = buildList {
                            if (canMoveEarlier(pages, index)) add(CustomAccessibilityAction(earlier) { vm.move(page.id, index - 1); true })
                            if (canMoveLater(pages, index)) add(CustomAccessibilityAction(later) { vm.move(page.id, index + 1); true })
                            add(CustomAccessibilityAction(delete) { vm.delete(page.id); true })
                        }
                    },
            ) {
                thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                if (loading) LoadingRing(Modifier.align(Alignment.Center), backdrop = thumb != null)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ClearText(label, Modifier.weight(1f).clearAndSetSemantics { }, style = Clear.type.footnote, role = TextRole.Secondary, maxLines = 2)
                IconButton48(ClearIcons.More, stringResource(R.string.pages_more, index + 1), { onMore(page.id) })
            }
        }
    }
}

@Composable
private fun UndoBar(onUndo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s).clip(ClearShapes.Pill).background(Clear.colors.segmentBackground)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = ClearSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearText(stringResource(R.string.pages_deleted), Modifier.weight(1f), style = Clear.type.subhead)
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onUndo).padding(horizontal = ClearSpacing.l), contentAlignment = Alignment.Center) {
            ClearText(stringResource(R.string.pages_undo), style = Clear.type.subhead.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Accent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreSheet(canEarlier: Boolean, canLater: Boolean, onEarlier: () -> Unit, onLater: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, shape = ClearShapes.Sheet, containerColor = Clear.colors.sheet) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = ClearSpacing.l)) {
            if (canEarlier) SheetRow(ClearIcons.Back, R.string.pages_move_earlier, onEarlier)
            if (canLater) SheetRow(ClearIcons.Chevron, R.string.pages_move_later, onLater)
            SheetRow(ClearIcons.Trash, R.string.pages_delete, onDelete, danger = true)
        }
    }
}

@Composable
private fun SheetRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, onClick: () -> Unit, danger: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = ClearSpacing.xl),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearIcon(icon, null, role = if (danger) IconRole.Danger else IconRole.Accent)
        ClearText(stringResource(label), role = if (danger) TextRole.Danger else TextRole.Primary)
    }
}

@Composable
private fun DeleteScanDialog(onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel, containerColor = Clear.colors.sheet,
        title = { ClearText(stringResource(R.string.pages_delete_scan_title), style = Clear.type.title) },
        text = { ClearText(stringResource(R.string.pages_delete_scan_message), role = TextRole.Secondary) },
        confirmButton = { DialogAction(R.string.action_delete, TextRole.Danger, onDelete) },
        dismissButton = { DialogAction(R.string.action_cancel, TextRole.Accent, onCancel) },
    )
}

@Composable
internal fun DialogAction(label: Int, role: TextRole, onClick: () -> Unit, enabled: Boolean = true) {
    Box(Modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.4f).clip(ClearShapes.Pill).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = ClearSpacing.l), contentAlignment = Alignment.Center) {
        ClearText(stringResource(label), style = Clear.type.headline, role = role)
    }
}
