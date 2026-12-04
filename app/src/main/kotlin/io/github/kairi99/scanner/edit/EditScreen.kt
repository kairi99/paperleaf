// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.render.PageUnavailableException
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import kotlinx.coroutines.delay

private const val PAGE_PREVIEW_PX = 1600
private const val FILTER_PREVIEW_PX = 160
private const val OFFER_MS = 6000L
private const val MESSAGE_MS = 6000L

/** One tool button. Later tasks add Crop, Retake and Reorder here, one line each. */
private class Tool(val icon: androidx.compose.ui.graphics.vector.ImageVector, @StringRes val label: Int, val onClick: () -> Unit)

@StringRes
private fun PageFilter.label() = when (this) {
    PageFilter.ORIGINAL -> R.string.filter_original
    PageFilter.ENHANCE -> R.string.filter_enhance
    PageFilter.LIGHTEN -> R.string.filter_lighten
    PageFilter.ECO -> R.string.filter_eco
    PageFilter.BW -> R.string.filter_bw
    PageFilter.GREYSCALE -> R.string.filter_greyscale
}

/**
 * Edit (mockup screen 5): swipeable pages, a tools row, the filter strip and Export. Reloads the document each time it
 * is shown. Pages and previews are scan pixels and are never recoloured by the theme.
 */
@Composable
fun EditScreen(vm: EditViewModel, onBack: () -> Unit, onExport: () -> Unit, onCrop: (String, CardSide) -> Unit, onRetake: (String, CardSide) -> Unit, onReorder: () -> Unit, onSign: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) vm.reload() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val c = Clear.colors
    val state = vm.state
    Column(Modifier.fillMaxSize().background(c.background).statusBarsPadding()) {
        val ready = state as? EditState.Ready
        val (n, m) = editTitleNumbers(vm.current, ready?.doc?.pages?.size ?: 0)
        Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
            IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack)
            ClearText(
                if (ready != null) stringResource(R.string.edit_title, n, m) else "", Modifier.weight(1f).semantics { heading() },
                style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2,
            )
            Spacer(Modifier.size(48.dp))
        }
        when (state) {
            EditState.Loading -> Box(Modifier.weight(1f).fillMaxWidth().background(c.stage), contentAlignment = Alignment.Center) { LoadingRing(announce = true) }
            EditState.Unavailable -> Unavailable(onBack, Modifier.weight(1f))
            is EditState.Ready -> EditBody(vm, state.doc.pages, onExport, onCrop, onRetake, onReorder, onSign, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Unavailable(onBack: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(ClearSpacing.xxl).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ClearSpacing.m, Alignment.CenterVertically),
    ) {
        ClearText(stringResource(R.string.damaged_title), style = Clear.type.title, textAlign = TextAlign.Center)
        ClearText(stringResource(R.string.damaged_message), role = TextRole.Secondary, textAlign = TextAlign.Center)
        PrimaryButton(stringResource(R.string.action_back), onBack, Modifier.padding(top = ClearSpacing.l))
    }
}

@Composable
private fun EditBody(vm: EditViewModel, pages: List<StoredPage>, onExport: () -> Unit, onCrop: (String, CardSide) -> Unit, onRetake: (String, CardSide) -> Unit, onReorder: () -> Unit, onSign: (String) -> Unit, modifier: Modifier) {
    val c = Clear.colors
    val pager = rememberPagerState(initialPage = vm.current.coerceIn(0, pages.lastIndex)) { vm.pages.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { vm.onPageShown(it) } }
    // A reload can move the current page (one was deleted elsewhere); the pager follows.
    LaunchedEffect(vm.current) { if (pager.currentPage != vm.current && vm.current < pager.pageCount) pager.scrollToPage(vm.current) }
    val page = pages[vm.current.coerceIn(0, pages.lastIndex)]
    var sideFor by rememberSaveable { mutableStateOf<String?>(null) } // the Front/Back sheet is open for "rotate", "crop" or "retake"

    BoxWithConstraints(modifier) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).heightIn(min = 120.dp).fillMaxWidth().background(c.stage)) {
                HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = ClearSpacing.l, beyondViewportPageCount = 1, key = { pages.getOrNull(it)?.id ?: it }) { i ->
                    val p = pages.getOrNull(i)
                    if (p != null) PageImage(vm, p, stringResource(R.string.edit_title, i + 1, pages.size))
                }
                vm.message?.let { msg ->
                    LaunchedEffect(msg) { delay(MESSAGE_MS); vm.dismissMessage() }
                    StatusPill(
                        stringResource(if (msg == EditMessage.StorageFull) R.string.camera_error_storage_full else R.string.camera_error_save_failed),
                        Modifier.align(Alignment.BottomCenter).padding(ClearSpacing.l),
                    )
                }
            }
            // At 200% text the sheet scrolls instead of pushing the page out of view.
            Column(
                Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.6f).clip(ClearShapes.Sheet).background(c.sheet)
                    .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = ClearSpacing.m, bottom = ClearSpacing.l),
            ) {
                vm.applyAllOffer?.let { filter ->
                    LaunchedEffect(filter) { delay(OFFER_MS); vm.dismissOffer() }
                    ApplyAllBar({ vm.applyFilterToAll(filter) })
                }
                val tools = listOf(
                    Tool(ClearIcons.Crop, R.string.edit_crop) { if (needsSideChoice(page)) sideFor = "crop" else onCrop(page.id, CardSide.FRONT) },
                    Tool(ClearIcons.Rotate, R.string.edit_rotate) { if (needsSideChoice(page)) sideFor = "rotate" else vm.rotate(page.id, CardSide.FRONT) },
                    Tool(ClearIcons.Camera, R.string.edit_retake) { if (needsSideChoice(page)) sideFor = "retake" else onRetake(page.id, CardSide.FRONT) },
                    Tool(ClearIcons.Reorder, R.string.edit_reorder, onReorder),
                    Tool(ClearIcons.Sign, R.string.edit_sign) { onSign(page.id) },
                )
                // Five tools: they scroll sideways when the text is big instead of being cut.
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = ClearSpacing.l), horizontalArrangement = Arrangement.spacedBy(ClearSpacing.xs)) {
                        tools.forEach { ToolButton(it) }
                    }
                }
                FilterStrip(vm, page)
                PrimaryButton(stringResource(R.string.action_export), onExport, Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.l).padding(top = ClearSpacing.m), icon = ClearIcons.Export)
            }
        }
    }
    sideFor?.let { action ->
        SideChoiceSheet(
            onPick = {
                sideFor = null
                when (action) { "crop" -> onCrop(page.id, it); "retake" -> onRetake(page.id, it); else -> vm.rotate(page.id, it) }
            },
            onDismiss = { sideFor = null },
        )
    }
}

/** The page as shown. A placeholder while it loads, and a short message when it can't be made. */
@Composable
private fun PageImage(vm: EditViewModel, page: StoredPage, description: String) {
    var shown by remember(page.id) { mutableStateOf<ImageBitmap?>(null) } // the old picture stays until the new one is ready
    var failed by remember(page.id) { mutableStateOf(false) }
    var loading by remember(page.id) { mutableStateOf(true) }
    LaunchedEffect(page) {
        loading = true
        try { shown = vm.preview(page, PAGE_PREVIEW_PX).asImageBitmap(); failed = false } catch (e: PageUnavailableException) { failed = true } finally { loading = false }
    }
    Box(Modifier.fillMaxSize().padding(ClearSpacing.l), contentAlignment = Alignment.Center) {
        val bitmap = shown
        when {
            failed -> ClearText(stringResource(R.string.edit_page_unavailable), role = TextRole.Secondary, textAlign = TextAlign.Center)
            bitmap != null -> Image(
                bitmap, description,
                Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height).shadow(8.dp).background(Color.White).alpha(if (loading) 0.6f else 1f),
                contentScale = ContentScale.Fit,
            )
            else -> Box(Modifier.fillMaxSize(0.7f).aspectRatio(0.707f).background(Clear.colors.segmentBackground).semantics { contentDescription = description })
        }
        if (loading) LoadingRing(backdrop = bitmap != null, announce = bitmap == null)
    }
}

@Composable
private fun ApplyAllBar(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.l).padding(bottom = ClearSpacing.s), contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(ClearShapes.Pill).background(Clear.colors.selectionTint)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .clickable(role = Role.Button, onClick = onClick).padding(horizontal = ClearSpacing.xl),
            verticalAlignment = Alignment.CenterVertically,
        ) { ClearText(stringResource(R.string.edit_apply_all), style = Clear.type.subhead.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Accent) }
    }
}

@Composable
private fun ToolButton(tool: Tool) {
    Column(
        Modifier.widthIn(min = 64.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = tool.onClick).padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs, Alignment.CenterVertically),
    ) {
        ClearIcon(tool.icon, null, role = IconRole.Accent)
        ClearText(stringResource(tool.label), style = Clear.type.caption, textAlign = TextAlign.Center)
    }
}


/** Six previews of this page. Tapping one saves it. The chosen one has a ring and a check, and is announced as selected. */
@Composable
private fun FilterStrip(vm: EditViewModel, page: StoredPage) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s),
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s),
    ) {
        PageFilter.entries.forEach { f -> FilterTile(vm, page, f, f == page.filter) { vm.setFilter(page.id, f) } }
    }
}

@Composable
private fun FilterTile(vm: EditViewModel, page: StoredPage, filter: PageFilter, selected: Boolean, onClick: () -> Unit) {
    val c = Clear.colors
    var shown by remember(page.id, filter) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(page.id, filter) { mutableStateOf(true) }
    // Keyed on the page without its filter, so choosing a filter keeps the six previews; an edit that changes the page remakes them.
    LaunchedEffect(page.copy(filter = PageFilter.ORIGINAL), filter) {
        loading = true
        try { shown = vm.preview(page, FILTER_PREVIEW_PX, filter).asImageBitmap() } catch (e: PageUnavailableException) { shown = null } finally { loading = false }
    }
    Column(
        Modifier.widthIn(min = 56.dp, max = 120.dp).heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs),
    ) {
        Box(
            Modifier.size(56.dp, 72.dp).clip(RoundedCornerShape(8.dp)).background(c.segmentBackground)
                .border(if (selected) 2.dp else 1.dp, if (selected) c.icon(IconRole.Accent) else c.edge, RoundedCornerShape(8.dp)),
        ) {
            shown?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (loading) LoadingRing(Modifier.align(Alignment.Center), 20.dp, backdrop = shown != null)
            if (selected) Box(
                Modifier.align(Alignment.TopEnd).padding(3.dp).size(18.dp).clip(CircleShape).background(c.accentFill),
                contentAlignment = Alignment.Center,
            ) { ClearIcon(ClearIcons.Check, null, Modifier.size(14.dp), IconRole.OnAccent) }
        }
        ClearText(
            stringResource(filter.label()), style = Clear.type.caption.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            role = if (selected) TextRole.Accent else TextRole.Secondary, textAlign = TextAlign.Center, maxLines = 2,
        )
    }
}
