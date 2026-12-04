// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.FilterQuality
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.nav.WordAction
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.theme.ClearShapes
import androidx.compose.material3.Icon
import kotlin.math.roundToInt

// Mockup .wb / .tag: the page is always white, so these colours are the same in both themes.
internal val TextBlue = Color(0xFF1B55C9)
internal val PicturePurple = Color(0xFF6446C8)
private const val PAGE_PX = 1600
private const val SWIPE_DP = 72

/**
 * Check Word file (mockup screen 8, .scr.word): header, the straightened page with tappable area outlines, the note line,
 * the "Page N of M" navigator (chevrons and swipe) and Create Word file, which is always available.
 */
@Composable
fun CheckWordScreen(
    vm: CheckWordViewModel, docId: String, action: WordAction,
    preview: suspend (StoredPage, Int) -> Bitmap,
    onCreate: (String, WordAction) -> Unit, onBack: () -> Unit,
) {
    val c = Clear.colors
    LaunchedEffect(Unit) { vm.start() }
    val swipe = with(LocalDensity.current) { SWIPE_DP.dp.toPx() }
    Column(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
        // .hdr: Back, centred title
        Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
            IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack)
            ClearText(
                stringResource(R.string.word_title), Modifier.weight(1f).padding(end = 48.dp).semantics { heading() },
                style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2,
            )
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().pointerInput(vm.index) {
                var dx = 0f
                detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                    if (dx <= -swipe) vm.goTo(vm.index + 1) else if (dx >= swipe) vm.goTo(vm.index - 1)
                }) { _, d -> dx += d }
            },
        ) {
            PageView(vm, preview, Modifier.weight(1f).fillMaxWidth().padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s))
            NoteLine(vm)
            PageNavigator(vm)
        }
        PrimaryButton(
            stringResource(R.string.word_create), { onCreate(docId, action) },
            Modifier.padding(start = ClearSpacing.l, end = ClearSpacing.l, top = ClearSpacing.s, bottom = 24.dp).fillMaxWidth(), enabled = vm.canCreate,
        )
    }
}

/** .note: 13 sp, text 2, accent info icon, centred, at least 20 dp tall. */
@Composable
private fun NoteLine(vm: CheckWordViewModel) {
    val s = vm.states.getOrNull(vm.index)
    val text = when {
        vm.tableNote -> R.string.word_table_note
        s is WordPageState.Ready && AreaFlag.EMPTY_PAGE in s.flags -> R.string.word_empty_page
        s is WordPageState.Ready && AreaFlag.LAYOUT_FAILED in s.flags -> R.string.word_layout_failed
        s is WordPageState.Failed -> R.string.word_page_failed
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 20.dp).padding(horizontal = ClearSpacing.l, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (text != null) {
            ClearIcon(ClearIcons.Info, null, Modifier.size(20.dp), IconRole.Accent)
            ClearText(stringResource(text), Modifier.weight(1f, fill = false), style = Clear.type.footnote, role = TextRole.Secondary, textAlign = TextAlign.Center)
        }
    }
}

/** .pnav: 48 dp circles with a 1.5 dp edge and accent chevrons around "Page N of M" (15 sp, semibold). */
@Composable
private fun PageNavigator(vm: CheckWordViewModel) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.l), horizontalArrangement = Arrangement.spacedBy(ClearSpacing.l, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavCircle(ClearIcons.Back, stringResource(R.string.word_previous_page), vm.index > 0) { vm.goTo(vm.index - 1) }
        ClearText(
            stringResource(R.string.word_page_of, vm.index + 1, vm.total.coerceAtLeast(1)),
            Modifier.widthIn(min = 104.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = Clear.type.subhead.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center,
        )
        NavCircle(ClearIcons.Chevron, stringResource(R.string.word_next_page), vm.index < vm.total - 1) { vm.goTo(vm.index + 1) }
    }
}

@Composable
private fun NavCircle(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).border(1.5.dp, Clear.colors.edge, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { ClearIcon(icon, null, Modifier, IconRole.Accent) }
}

/** .wpg: the page fitted into the space, white, with a shadow; outlines on top; a ring over it while the page is found. */
@Composable
private fun PageView(vm: CheckWordViewModel, preview: suspend (StoredPage, Int) -> Bitmap, modifier: Modifier) {
    val page = vm.states.getOrNull(vm.index)?.let { vm.pageAt(vm.index) }
    val bitmap by produceState<Bitmap?>(null, page?.id) { value = null; value = page?.let { try { preview(it, PAGE_PX) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } } }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val aspect = bitmap?.let { it.width.toFloat() / it.height } ?: 0.707f
        val w = minOf(maxWidth, maxHeight * aspect); val h = w / aspect
        val state = vm.states.getOrNull(vm.index)
        Box(Modifier.size(w, h).shadow(8.dp).background(Color.White)) {
            bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), filterQuality = FilterQuality.Medium) }
            if (state is WordPageState.Ready) Areas(vm, state, w.value, h.value)
            if (state == null || state is WordPageState.Detecting || state is WordPageState.Waiting || bitmap == null && state !is WordPageState.Failed) {
                LoadingRing(Modifier.align(Alignment.Center), size = 36.dp, backdrop = true, announce = true)
            }
        }
    }
}

@Composable
private fun Areas(vm: CheckWordViewModel, state: WordPageState.Ready, wDp: Float, hDp: Float) {
    val density = LocalDensity.current.density
    val rects = state.areas.map { Rect4(it.box[0].toFloat() * wDp, it.box[1].toFloat() * hDp, it.box[2].toFloat() * wDp, it.box[3].toFloat() * hDp) }
    val touch = touchRegions(rects, 48f)
    val n = state.areas.size
    Box(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
        // Outlines and chips first, tap regions above them, so a chip never blocks a tap.
        state.areas.forEachIndexed { i, a -> Outline(a, rects[i], vm.selected == i, wDp, hDp) }
        state.areas.forEachIndexed { i, a ->
            val t = touch[i]
            val label = stringResource(
                when { a.kind == AreaKind.TABLE -> R.string.word_area_table; a.asText -> R.string.word_area_text; else -> R.string.word_area_picture }, i + 1, n,
            )
            val switchLabel = stringResource(if (a.asText) R.string.word_switch_to_picture else R.string.word_switch_to_text)
            Box(
                Modifier.offset(t.left.dp, t.top.dp).size((t.right - t.left).dp, (t.bottom - t.top).dp)
                    .clickable(role = Role.Button, onClickLabel = if (a.kind == AreaKind.TABLE) null else switchLabel) { vm.tap(i) }
                    .semantics {
                        contentDescription = label; selected = vm.selected == i; traversalIndex = i.toFloat() // reading order, also for TalkBack
                        if (a.kind != AreaKind.TABLE) customActions = listOf(CustomAccessibilityAction(switchLabel) { vm.tap(i); true })
                    },
            )
        }
    }
}

/** .wb: Text solid blue 1.75 dp, Picture dashed purple; selected 4 dp with a tint and a soft ring. .tag: 24 dp pill outside the area. */
@Composable
private fun Outline(a: ShownArea, r: Rect4, selected: Boolean, pageW: Float, pageH: Float) {
    val picture = !a.asText
    val density = LocalDensity.current.density
    val colour = if (picture) PicturePurple else TextBlue
    Box(
        Modifier.offset(r.left.dp, r.top.dp).size((r.right - r.left).dp, (r.bottom - r.top).dp).drawBehind {
            val dash = if (picture) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())) else null
            val sw = (if (selected) 4.dp else 1.75.dp).toPx()
            if (selected) {
                drawRoundRect(colour.copy(alpha = 0.16f), Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), CornerRadius(2.dp.toPx()))
                drawRoundRect(colour.copy(alpha = 0.28f), Offset(-3.dp.toPx() + sw / 2, -3.dp.toPx() + sw / 2), Size(size.width + 6.dp.toPx() - sw, size.height + 6.dp.toPx() - sw), CornerRadius(4.dp.toPx()), style = Stroke(3.dp.toPx()))
            }
            drawRoundRect(colour, Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), CornerRadius(2.dp.toPx()), style = Stroke(sw, pathEffect = dash))
        }.clearAndSetSemantics {},
    ) {
        val (label, icon) = when {
            a.kind == AreaKind.TABLE -> R.string.word_chip_table to ClearIcons.Photos
            a.asText -> R.string.word_chip_text to ClearIcons.Text
            else -> R.string.word_chip_picture to ClearIcons.Photos
        }
        // A fixed 24 dp circle at the top-left corner, whatever the area size (it may overflow a thin area).
        Box(Modifier.align(Alignment.TopStart).offset(3.dp, 3.dp).requiredSize(24.dp).clip(CircleShape).background(colour), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(14.dp), tint = Color.White)
        }
        if (selected) {
            // The label sits just outside the area: above it, or below when the page ends right above the area.
            val above = r.top >= 28f
            Box(
                Modifier.align(Alignment.TopStart).wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset(0.dp, if (above) (-28).dp else (r.bottom - r.top + 4).dp).height(24.dp).clip(CircleShape).background(colour).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Text(stringResource(label), color = Color.White, style = Clear.type.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp), maxLines = 1)
            }
        }
    }
}
