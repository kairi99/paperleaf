// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.render.PageUnavailableException
import io.github.kairi99.scanner.render.drawSignatureGeometry
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SideBySideOrStacked
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole

private const val PREVIEW_PX = 1600
private val BOX_BLUE = Color(0xFF2F6FE0) // mockup .sbx: edge and handles, same in both themes (drawn on white paper)

/**
 * Place signature (mockup 15): the page with the signature's box and corner handles, Move and Size buttons, Delete and Done.
 * Dragging and pinching act on the selected signature; every drag has a button and a TalkBack action. With no saved signature it
 * first goes to the drawing pad ([onDraw], once), then comes back here.
 */
@Composable
fun SignPlaceScreen(vm: SignPlaceViewModel, onDraw: () -> Unit, onLeave: () -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    var drew by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm.loaded, vm.saved.isEmpty(), vm.page == null) { if (vm.loaded && vm.saved.isEmpty() && vm.page != null && !drew) { drew = true; onDraw() } }
    LaunchedEffect(vm.finished) { if (vm.finished) onLeave() }
    val c = Clear.colors
    Column(Modifier.fillMaxSize().background(c.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
            IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onLeave)
            ClearText(stringResource(R.string.sign_title), Modifier.weight(1f).padding(end = 48.dp).semantics { heading() }, style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2)
        }
        Box(Modifier.weight(1f).heightIn(min = 120.dp).fillMaxWidth().background(c.stage)) { Stage(vm) }
        // At 200% text the controls scroll instead of pushing the page out of view.
        Column(
            Modifier.fillMaxWidth().heightIn(max = 340.dp).clip(ClearShapes.Sheet).background(c.sheet).verticalScroll(rememberScrollState())
                .navigationBarsPadding().padding(top = ClearSpacing.m, bottom = ClearSpacing.l, start = ClearSpacing.l, end = ClearSpacing.l),
            verticalArrangement = Arrangement.spacedBy(ClearSpacing.s),
        ) {
            if (vm.saved.size > 1) Picker(vm)
            if (vm.saved.isEmpty() && vm.loaded) {
                ClearText(stringResource(R.string.sign_none), role = TextRole.Secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                SecondaryButton(stringResource(R.string.sign_draw), onDraw, Modifier.fillMaxWidth(), icon = ClearIcons.Sign)
            } else {
                val on = vm.selected != null
                Controls(stringResource(R.string.sign_move), on, listOf(
                    Triple(ClearIcons.Left, R.string.nudge_left) { vm.move(-NUDGE_STEP, 0.0) }, Triple(ClearIcons.Up, R.string.nudge_up) { vm.move(0.0, -NUDGE_STEP) },
                    Triple(ClearIcons.Down, R.string.nudge_down) { vm.move(0.0, NUDGE_STEP) }, Triple(ClearIcons.Right, R.string.nudge_right) { vm.move(NUDGE_STEP, 0.0) },
                ))
                Controls(stringResource(R.string.sign_size), on, listOf(
                    Triple(ClearIcons.Minus, R.string.sign_smaller) { vm.size(1 - SIZE_STEP) }, Triple(ClearIcons.Plus, R.string.sign_bigger) { vm.size(1 + SIZE_STEP) },
                ))
            }
            if (vm.failed) ClearText(stringResource(R.string.sign_failed), role = TextRole.Danger, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            SideBySideOrStacked(
                secondary = { SecondaryButton(stringResource(R.string.action_delete), vm::deleteSelected, Modifier.fillMaxWidth(), enabled = vm.selected != null) },
                primary = { PrimaryButton(stringResource(R.string.action_done), vm::done, Modifier.fillMaxWidth(), enabled = vm.page != null) },
                modifier = Modifier.padding(top = ClearSpacing.xs),
            )
        }
    }
}

@Composable
private fun Controls(label: String, enabled: Boolean, buttons: List<Triple<androidx.compose.ui.graphics.vector.ImageVector, Int, () -> Unit>>) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ClearSpacing.xs)) {
        ClearText(label, Modifier.widthIn(min = 72.dp), style = Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold), role = TextRole.Secondary)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ClearSpacing.xs)) {
            buttons.forEach { (icon, desc, click) ->
                Box(Modifier.clip(CircleShape).border(1.5.dp, Clear.colors.edge, CircleShape)) { IconButton48(icon, stringResource(desc), click, enabled = enabled) }
            }
        }
    }
}

/** One tile per saved signature: tapping puts it on the page (or selects it). Always white paper with the signature's own ink. */
@Composable
private fun Picker(vm: SignPlaceViewModel) {
    val c = Clear.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ClearSpacing.s)) {
        vm.saved.forEachIndexed { i, s ->
            val onPage = vm.placed.any { it.sigId == s.id }; val sel = vm.selected == s.id
            val label = stringResource(if (onPage) R.string.sign_pick_added else R.string.sign_pick, i + 1, vm.saved.size)
            Canvas(
                Modifier.size(96.dp, 48.dp).clip(ClearShapes.Thumb).background(Color.White)
                    .border(if (sel) 2.dp else 1.dp, if (sel) c.icon(IconRole.Accent) else c.separator, ClearShapes.Thumb)
                    .selectable(sel, role = Role.RadioButton, onClick = { vm.place(s.id) }).semantics { contentDescription = label }.padding(4.dp),
            ) { drawSignature(s.strokes.map { it.points }, inkColor(s.ink), 1.5.dp.toPx()) }
        }
    }
}

@Composable
private fun Stage(vm: SignPlaceViewModel) {
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(vm.page) {
        if (vm.page == null) return@LaunchedEffect
        try { bitmap = vm.preview(PREVIEW_PX)?.asImageBitmap(); failed = false } catch (e: PageUnavailableException) { failed = true }
    }
    Box(Modifier.fillMaxSize().padding(ClearSpacing.l), contentAlignment = Alignment.Center) {
        val bmp = bitmap
        when {
            failed -> ClearText(stringResource(R.string.edit_page_unavailable), role = TextRole.Secondary, textAlign = TextAlign.Center)
            bmp == null -> LoadingRing(announce = true)
            else -> PageWithBoxes(vm, bmp)
        }
    }
}

@Composable
private fun PageWithBoxes(vm: SignPlaceViewModel, bmp: ImageBitmap) {
    var pageSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val boxDescription = stringResource(R.string.sign_box)
    val actions = listOf(
        R.string.nudge_left to { vm.move(-NUDGE_STEP, 0.0) }, R.string.nudge_right to { vm.move(NUDGE_STEP, 0.0) },
        R.string.nudge_up to { vm.move(0.0, -NUDGE_STEP) }, R.string.nudge_down to { vm.move(0.0, NUDGE_STEP) },
        R.string.sign_bigger to { vm.size(1 + SIZE_STEP) }, R.string.sign_smaller to { vm.size(1 - SIZE_STEP) },
    ).map { (id, f) -> CustomAccessibilityAction(stringResource(id)) { f(); true } }
    Box(
        Modifier.aspectRatio(bmp.width.toFloat() / bmp.height).background(Color.White).onSizeChanged { pageSize = it }
            .pointerInput(Unit) { // drag moves and pinch sizes the selected signature, wherever the fingers are
                detectTransformGestures { _, pan, zoom, _ ->
                    if (pageSize.width > 0 && pageSize.height > 0) { vm.move(pan.x.toDouble() / pageSize.width, pan.y.toDouble() / pageSize.height); if (zoom != 1f) vm.size(zoom.toDouble()) }
                }
            },
    ) {
        Image(bmp, null, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            for (p in vm.placed) {
                val s = vm.saved.firstOrNull { it.id == p.sigId } ?: continue
                if (!validBox(p.box)) continue
                drawIntoCanvas { drawSignatureGeometry(it.nativeCanvas, signatureGeometry(p.box, s, this.size.width.toInt(), this.size.height.toInt())) }
            }
        }
        val sel = vm.placed.firstOrNull { it.sigId == vm.selected }
        if (sel != null && validBox(sel.box) && pageSize.width > 0) {
            val x0 = (sel.box[0] * pageSize.width).toFloat(); val y0 = (sel.box[1] * pageSize.height).toFloat(); val x1 = (sel.box[2] * pageSize.width).toFloat(); val y1 = (sel.box[3] * pageSize.height).toFloat()
            Box(
                Modifier.offset { androidx.compose.ui.unit.IntOffset(x0.toInt(), y0.toInt()) }.size(with(density) { (x1 - x0).toDp() }, with(density) { (y1 - y0).toDp() })
                    .border(2.dp, BOX_BLUE, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(BOX_BLUE.copy(alpha = 0.10f))
                    .semantics { contentDescription = boxDescription; customActions = actions },
            )
            BoxCorner.entries.forEach { corner ->
                val cx = if (corner.right) x1 else x0; val cy = if (corner.bottom) y1 else y0
                val cornerX by rememberUpdatedState(cx); val cornerY by rememberUpdatedState(cy)
                val name = stringResource(when (corner) { BoxCorner.TL -> R.string.sign_corner_tl; BoxCorner.TR -> R.string.sign_corner_tr; BoxCorner.BR -> R.string.sign_corner_br; BoxCorner.BL -> R.string.sign_corner_bl })
                val label = stringResource(R.string.sign_corner, name)
                var drag by remember { mutableStateOf(Offset.Zero) }
                // 48 dp touch area around the 12 dp visible handle (mockup .sbx u)
                Box(
                    Modifier.offset { androidx.compose.ui.unit.IntOffset((cx - 24.dp.toPx()).toInt(), (cy - 24.dp.toPx()).toInt()) }.size(48.dp)
                        .semantics { contentDescription = label }
                        .pointerInput(corner) {
                            detectDragGestures(onDragStart = { drag = Offset(cornerX, cornerY) }) { change, amount ->
                                change.consume(); drag += amount
                                vm.dragCorner(corner, (drag.x / pageSize.width).toDouble(), (drag.y / pageSize.height).toDouble())
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White).border(2.5.dp, BOX_BLUE, CircleShape)) }
            }
        }
    }
}
