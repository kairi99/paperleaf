// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.importing.ImportState
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.TertiaryButton
import androidx.compose.ui.unit.sp
import io.github.kairi99.scanner.ui.theme.ClearColors
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import io.github.kairi99.scanner.ui.components.IconButton48
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.GroupedListRow
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole

/**
 * Home (mockup screens 1 and 12). The list is lazy and scrolls above the Scan button, so the button never covers a row.
 * Rows open their Document page; damaged rows do nothing. The search text survives rotation. The Settings gear shows once
 * [onSettings] is given. Import photos uses the system photo picker (no permission, so it works without camera access); the import runs in
 * the app, shows its progress here, and opens Edit on the first imported page when it ends while Home is shown.
 * The list is reloaded whenever Home is shown again (also after the camera, because the entry resumes).
 */
@Composable
fun HomeScreen(
    vm: HomeViewModel, onScan: () -> Unit, onOpen: (String) -> Unit, onImported: (docId: String, pageId: String?) -> Unit, onSettings: (() -> Unit)? = null,
) {
    val locale = LocalConfiguration.current.locales[0] // the app's language, the activity context is wrapped by withAppLanguage
    val owner = LocalLifecycleOwner.current
    val importer = (LocalContext.current.applicationContext as PaperleafApp).importer
    DisposableEffect(owner, locale) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refresh(locale)
            importer.homeShown.set(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); importer.homeShown.set(false) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(IMPORT_MAX_ITEMS)) { uris -> importer.start(uris) }
    val importState by importer.state.collectAsState()
    var skipped by rememberSaveable { mutableIntStateOf(0) }
    var noEdges by rememberSaveable { mutableStateOf(false) }
    (importState as? ImportState.Finished)?.let { done ->
        LaunchedEffect(done) {
            skipped = done.result.skipped
            noEdges = done.result.noEdges
            importer.consume()
            if (done.openEdit && done.result.docId != null) onImported(done.result.docId, done.result.firstPageId)
        }
    }
    val state = vm.state
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(Clear.colors.background).safeDrawingPadding()) {
        // Lazy: rows and thumbnails off screen are released, so memory does not grow with the number of scans.
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = ClearSpacing.l)) {
            if (state != null && state.isEmpty) {
                item(key = "empty", contentType = "empty") { EmptyHome(onSettings) }
            } else {
                item(key = "title", contentType = "title") { Title(onSettings) }
                if (state != null) item(key = "search", contentType = "search") { SearchField(query, { query = it }, Modifier.padding(bottom = ClearSpacing.l)) }
                val rows = state?.let { visibleRows(it.rows, query) }.orEmpty()
                if (state != null && rows.isEmpty()) item(key = "none", contentType = "none") {
                    ClearText(stringResource(R.string.home_no_matches), Modifier.fillMaxWidth().padding(ClearSpacing.l), role = TextRole.Secondary, textAlign = TextAlign.Center)
                }
                itemsIndexed(rows, key = { _, r -> r.key }, contentType = { _, r -> r::class }) { i, row ->
                    HomeRowItem(vm, row, i, rows.size, onOpen)
                }
                item(key = "end", contentType = "end") { Box(Modifier.size(ClearSpacing.l)) } // room above the Scan button
            }
        }
        Column(Modifier.fillMaxWidth().padding(ClearSpacing.l), verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs)) {
            val running = importState as? ImportState.Running
            if (running != null) ImportProgress(running)
            else if (skipped > 0 || noEdges) ImportNotice(skipped, noEdges) { skipped = 0; noEdges = false }
            PrimaryButton(stringResource(R.string.action_scan), onScan, Modifier.fillMaxWidth(), icon = ClearIcons.Scan)
            TertiaryButton(
                stringResource(R.string.action_import_photos), { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                Modifier.fillMaxWidth(), enabled = running == null, icon = ClearIcons.Photos, fontSize = 14.sp,
            )
        }
    }
}

private const val IMPORT_MAX_ITEMS = 30

/** Not blocking: Home stays usable. Announced politely as it changes. */
@Composable
private fun ImportProgress(state: ImportState.Running) {
    val count = stringResource(R.string.import_progress, state.done, state.total)
    Row(
        Modifier.fillMaxWidth().padding(bottom = ClearSpacing.xs).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ClearText(stringResource(R.string.import_progress_title), style = Clear.type.headline)
        ClearText(count, role = TextRole.Secondary)
    }
}

/** Says how many photos were skipped and, once, that some had no page edges found; the close button is a 48 dp target. */
@Composable
private fun ImportNotice(count: Int, noEdges: Boolean, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = ClearSpacing.xs).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (count > 0) ClearText(pluralStringResource(R.plurals.import_skipped, count, count), role = TextRole.Secondary)
            if (noEdges) ClearText(stringResource(R.string.camera_edges_not_found), role = TextRole.Secondary)
        }
        IconButton48(ClearIcons.Close, stringResource(R.string.action_close), onDismiss)
    }
}

@Composable
private fun Title(onSettings: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(vertical = ClearSpacing.l), verticalAlignment = Alignment.CenterVertically) {
    ClearText(stringResource(R.string.home_title), Modifier.weight(1f), style = Clear.type.largeTitle)
    if (onSettings != null) IconButton48(ClearIcons.Settings, stringResource(R.string.action_settings), onSettings)
}

@Composable
private fun EmptyHome(onSettings: (() -> Unit)?) {
    Title(onSettings)
    val c = Clear.colors
    val dark = c === ClearColors.Dark // the chosen theme, not the phone's
    val picture = remember(dark, c) {
        emptyIllustration(
            background = if (dark) Color(0xFF1B2336) else Color(0xFFE1E9FB),
            frame = c.icon(IconRole.Accent), dot = c.accentFill, plus = c.text(TextRole.OnAccent),
        )
    }
    Column(Modifier.fillMaxWidth().padding(top = ClearSpacing.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(rememberVectorPainter(picture), null, Modifier.size(208.dp, 166.dp))
        ClearText(stringResource(R.string.empty_title), Modifier.padding(top = ClearSpacing.l), style = Clear.type.title, maxLines = 3)
        ClearText(
            stringResource(R.string.empty_message), Modifier.padding(top = ClearSpacing.s).fillMaxWidth(0.8f),
            style = Clear.type.subhead, role = TextRole.Secondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun HomeRowItem(vm: HomeViewModel, row: HomeRow, index: Int, count: Int, onOpen: (String) -> Unit) {
    val showDivider = index > 0
    val (top, bottom) = cardEnds(index, count)
    val r = 20.dp // ClearShapes.Card
    val shape = RoundedCornerShape(topStart = if (top) r else 0.dp, topEnd = if (top) r else 0.dp, bottomStart = if (bottom) r else 0.dp, bottomEnd = if (bottom) r else 0.dp)
    val card = Modifier.fillMaxWidth().clip(shape).background(Clear.colors.card).border(1.dp, Clear.colors.cardRing, shape)
    when (row) {
        is HomeRow.Scan -> {
            val pages = pluralStringResource(R.plurals.home_pages, row.pageCount, row.pageCount)
            val label = rowLabel(row.name, pages, row.date)
            GroupedListRow(
                row.name, { onOpen(row.id) },
                // clearAndSetSemantics drops the row's own click, so the click and button role are set here with the one label
                card.clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { onOpen(row.id); true } },
                subtitle = rowSubtitle(pages, row.date),
                leading = { Thumb(vm, row.id, row.firstPage) }, showDivider = showDivider,
            )
        }
        is HomeRow.Broken -> {
            val title = stringResource(R.string.damaged_title)
            val message = stringResource(R.string.damaged_message)
            GroupedListRow(
                title, null, card.clearAndSetSemantics { contentDescription = "$title, $message" },
                subtitle = message, leading = { ThumbBox(null) }, showDivider = showDivider, showChevron = false,
            )
        }
    }
}

@Composable
private fun Thumb(vm: HomeViewModel, docId: String, page: StoredPage) {
    var loading by remember(docId, page.id) { mutableStateOf(true) }
    val bitmap = produceState<ImageBitmap?>(null, docId, page.id) { try { value = vm.thumbnail(docId, page) } finally { loading = false } }.value
    ThumbBox(bitmap, loading)
}

/** The mockup's .th page frame: white, thin edge, the whole page shown; empty white when there is no picture. */
@Composable
private fun ThumbBox(bitmap: ImageBitmap?, loading: Boolean = false) {
    val frame = RoundedCornerShape(4.dp)
    Box(Modifier.size(40.dp, 52.dp).clip(frame).background(Color.White).border(1.dp, Clear.colors.edge, frame)) { // whole page, never cropped
        if (bitmap != null) Image(BitmapPainter(bitmap), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (loading) LoadingRing(Modifier.align(Alignment.Center), 20.dp)
    }
}
