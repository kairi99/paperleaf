// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.clip
import io.github.kairi99.scanner.ui.components.TertiaryButton
import io.github.kairi99.scanner.ui.components.SideBySideOrStacked
import io.github.kairi99.scanner.ui.theme.ClearShapes
import kotlin.math.atan2
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val NUDGE = 0.01
private const val ZOOM = 2.5f
private const val INVALID_MS = 3000L
private val MAGNIFIER = 110.dp
private val TOUCH = 48.dp
private val DARK = Color(0xFF1C1C1E)
private val HANDLE_BLUE = Color(0xFF2F6FE0) // mockup .hc and .he stroke

/** Handles 0..3 are the corners (TL, TR, BR, BL); 4..7 are the edge midpoints (top, right, bottom, left). */
private fun handlePoint(c: List<Double>, h: Int): Pair<Double, Double> =
    if (h < 4) c[2 * h] to c[2 * h + 1]
    else { val (a, b) = edgeCorners(h - 4); (c[2 * a] + c[2 * b]) / 2 to (c[2 * a + 1] + c[2 * b + 1]) / 2 }

private fun moved(c: List<Double>, h: Int, dx: Double, dy: Double) = if (h < 4) nudge(c, h, dx, dy) else moveEdge(c, h - 4, dx, dy)

private val HANDLE_LABELS = listOf(
    R.string.corner_top_left, R.string.corner_top_right, R.string.corner_bottom_right, R.string.corner_bottom_left,
    R.string.edge_top, R.string.edge_right, R.string.edge_bottom, R.string.edge_left,
)

/**
 * Adjust corners (mockup screen 4): the whole upright photo (page rotation does not apply), shown with Fit, with 4
 * corner and 4 edge handles. A move that would not make a page shape is not applied. The scan is never recoloured.
 */
@Composable
fun CornersScreen(vm: CornersViewModel, onBack: () -> Unit) {
    val c = Clear.colors
    var invalid by remember { mutableIntStateOf(0) } // counts refused moves; each one restarts the message
    val onRefused: () -> Unit = { invalid++ }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) { // dark surround in both themes
        val landscape = maxWidth > maxHeight
        val bottom: @Composable (Modifier) -> Unit = { m -> BottomBar(vm, onBack, m, landscape) }
        val photo: @Composable (Modifier) -> Unit = { m -> PhotoArea(vm, invalid, onRefused, m) }
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(CircleShape).background(c.statusPill)) { IconButton48(ClearIcons.Back, stringResource(R.string.action_back), onBack, role = IconRole.Primary) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ClearText(
                        stringResource(R.string.corners_title), Modifier.clip(ClearShapes.Pill).background(c.statusPill).padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.s)
                            .semantics { heading() },
                        style = Clear.type.headline, textAlign = TextAlign.Center, maxLines = 2,
                    )
                }
                Spacer(Modifier.size(48.dp))
            }
            if (landscape) Row(Modifier.weight(1f).fillMaxWidth()) {
                photo(Modifier.weight(1f).fillMaxSize()); bottom(Modifier.width(280.dp).fillMaxSize())
            } else Column(Modifier.weight(1f).fillMaxWidth()) {
                photo(Modifier.weight(1f).fillMaxWidth()); bottom(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.45f)) // scrolls at 200% text
            }
        }
    }
}

@Composable
private fun BottomBar(vm: CornersViewModel, onBack: () -> Unit, modifier: Modifier, landscape: Boolean) {
    val ready = vm.status == CornersViewModel.Status.Ready
    Column(
        modifier.clip(if (landscape) ClearShapes.SheetEnd else ClearShapes.Sheet).background(Clear.colors.sheet).verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = ClearSpacing.l, end = ClearSpacing.l, top = ClearSpacing.m, bottom = ClearSpacing.l),
        verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs),
    ) {
        vm.saveError?.let {
            StatusPill(stringResource(if (it == EditMessage.StorageFull) R.string.camera_error_storage_full else R.string.camera_error_save_failed), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        TertiaryButton(stringResource(R.string.corners_reset), vm::resetToDetected, Modifier.fillMaxWidth(), enabled = ready && !vm.saving, icon = ClearIcons.Reset)
        SideBySideOrStacked(
            { SecondaryButton(stringResource(R.string.action_cancel), onBack) },
            { PrimaryButton(stringResource(R.string.corners_apply), { vm.apply(onBack) }, enabled = ready && !vm.saving) },
        )
    }
}

@Composable
private fun PhotoArea(vm: CornersViewModel, invalidCount: Int, onRefused: () -> Unit, modifier: Modifier) {
    val bitmap = vm.bitmap
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            vm.status == CornersViewModel.Status.Unavailable -> ClearText(stringResource(R.string.edit_page_unavailable), role = TextRole.Secondary, textAlign = TextAlign.Center, modifier = Modifier.padding(ClearSpacing.l))
            bitmap != null -> Editor(vm, bitmap.asImageBitmap(), onRefused)
            else -> LoadingRing(announce = true)
        }
        if (invalidCount > 0) {
            var showing by remember(invalidCount) { mutableStateOf(true) }
            LaunchedEffect(invalidCount) { delay(INVALID_MS); showing = false }
            if (showing) StatusPill(stringResource(R.string.corners_invalid), Modifier.align(Alignment.BottomCenter).padding(ClearSpacing.l).semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@Composable
private fun Editor(vm: CornersViewModel, image: ImageBitmap, onRefused: () -> Unit) {
    val density = LocalDensity.current
    val corners by rememberUpdatedState(vm.corners)
    val refused by rememberUpdatedState(onRefused)
    var active by remember { mutableStateOf<Int?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(ClearSpacing.l)) {
        val aw = with(density) { maxWidth.toPx() }; val ah = with(density) { maxHeight.toPx() }
        // Fit: the photo's own proportions, as large as the area allows. All maths below is in this rectangle.
        val fit = minOf(aw / image.width, ah / image.height)
        val w = image.width * fit; val h = image.height * fit
        val left = (aw - w) / 2; val top = (ah - h) / 2
        fun pos(h2: Int): Offset { val (x, y) = handlePoint(corners, h2); return Offset(left + x.toFloat() * w, top + y.toFloat() * h) }
        val touchRadius = with(density) { TOUCH.toPx() } / 2

        Box(
            Modifier.fillMaxSize().pointerInput(w, h, left, top) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val nearest = (0 until 8).minByOrNull { hypot((pos(it) - down.position).x, (pos(it) - down.position).y) } ?: return@awaitEachGesture
                    if (hypot((pos(nearest) - down.position).x, (pos(nearest) - down.position).y) > touchRadius) return@awaitEachGesture
                    val startCorners = corners
                    active = nearest
                    var wasRefused = false
                    // Each move starts again from where the drag began, so a refused move leaves the last valid place and
                    // the handle follows the finger again once the finger is back in a valid place.
                    drag(down.id) { change ->
                        val d = change.position - down.position
                        val ok = vm.move(moved(startCorners, nearest, d.x.toDouble() / w, d.y.toDouble() / h))
                        if (!ok && !wasRefused) refused()
                        wasRefused = !ok
                        change.consume()
                    }
                    active = null
                }
            },
        ) {
            Image(image, stringResource(R.string.corners_photo), Modifier.offset { IntOffset(left.roundToInt(), top.roundToInt()) }.size(with(density) { w.toDp() }, with(density) { h.toDp() }))
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
                val pts = List(4) { pos(it) }
                val outline = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1..3) lineTo(pts[i].x, pts[i].y); close() }
                clipPath(outline, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.5f), Offset(left, top), Size(w, h)) } // dim outside the quad
                drawPath(outline, DARK, style = Stroke(5.dp.toPx())); drawPath(outline, Color.White, style = Stroke(2.5.dp.toPx()))
                for (i in 4 until 8) { // edge handles: 24x9 pills lying along their edge
                    val p = pos(i); val (a, b) = edgeCorners(i - 4)
                    val deg = Math.toDegrees(atan2((pts[b].y - pts[a].y).toDouble(), (pts[b].x - pts[a].x).toDouble())).toFloat()
                    rotate(deg, p) {
                        val pw = 24.dp.toPx(); val ph = 9.dp.toPx(); val sw = 2.5.dp.toPx()
                        drawRoundRect(Color.White, p - Offset(pw / 2, ph / 2), Size(pw, ph), CornerRadius(ph / 2))
                        drawRoundRect(HANDLE_BLUE, p - Offset(pw / 2 - sw / 2, ph / 2 - sw / 2), Size(pw - sw, ph - sw), CornerRadius(ph / 2 - sw / 2), style = Stroke(sw))
                    }
                }
                for (i in 0 until 4) { // corner handles: 24 dp circles
                    val p = pos(i); val r = (if (i == active) 14.dp else 12.dp).toPx(); val sw = 3.5.dp.toPx()
                    drawCircle(Color.White, r - sw / 2, p); drawCircle(HANDLE_BLUE, r - sw / 2, p, style = Stroke(sw))
                }
            }
            // Invisible 48 dp targets that give each handle a TalkBack name and the nudge actions.
            for (i in 0 until 8) {
                val p = pos(i)
                val label = stringResource(HANDLE_LABELS[i])
                val actions = listOf(
                    stringResource(R.string.nudge_left) to (-NUDGE to 0.0), stringResource(R.string.nudge_right) to (NUDGE to 0.0),
                    stringResource(R.string.nudge_up) to (0.0 to -NUDGE), stringResource(R.string.nudge_down) to (0.0 to NUDGE),
                ).map { (name, d) -> CustomAccessibilityAction(name) { if (!vm.move(moved(vm.corners, i, d.first, d.second))) refused(); true } }
                Box(
                    Modifier.offset { IntOffset((p.x - touchRadius).roundToInt(), (p.y - touchRadius).roundToInt()) }.size(TOUCH)
                        .semantics { contentDescription = label; customActions = actions },
                )
            }
            active?.let { Magnifier(image, vm.corners, it, pos(it), w, h, aw) }
        }
    }
}

/** A round 2.5x view of the same bitmap around handle [h], in the top corner opposite to the finger. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Magnifier(
    image: ImageBitmap, c: List<Double>, h: Int, finger: Offset, w: Float, ht: Float, areaW: Float,
) {
    val onLeft = finger.x > areaW / 2 // finger on the right half: magnifier goes top left, and the reverse
    Canvas(
        Modifier.align(if (onLeft) Alignment.TopStart else Alignment.TopEnd).size(MAGNIFIER).clip(CircleShape).background(Color.Black)
            .clearAndSetSemantics { },
    ) {
        val s = ZOOM * (w / image.width) // screen pixels per bitmap pixel
        val centre = Offset(size.width / 2, size.height / 2)
        val (hx, hy) = handlePoint(c, h)
        val bx = (hx * image.width).toFloat(); val by = (hy * image.height).toFloat()
        withTransform({ translate(centre.x - bx * s, centre.y - by * s); scale(s, s, Offset.Zero) }) { drawImage(image) }
        // Screen position of corner k in the magnifier.
        fun at(k: Int) = Offset(centre.x + ((c[2 * k] - hx) * w * ZOOM).toFloat(), centre.y + ((c[2 * k + 1] - hy) * ht * ZOOM).toFloat())
        val lines = if (h < 4) listOf((h + 3) % 4, (h + 1) % 4).map { centre to at(it) } else edgeCorners(h - 4).let { (a, b) -> listOf(at(a) to at(b)) }
        for ((a, b) in lines) { drawLine(DARK, a, b, 4.dp.toPx()); drawLine(Color.White, a, b, 2.dp.toPx()) }
        val arm = 14.dp.toPx(); val gap = 3.dp.toPx()
        for (v in listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))) {
            drawLine(DARK, centre + v * gap, centre + v * arm, 4.dp.toPx()); drawLine(Color.White, centre + v * gap, centre + v * arm, 2.dp.toPx())
        }
        drawCircle(DARK, size.minDimension / 2 - 1.5.dp.toPx(), centre, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, size.minDimension / 2 - 1.5.dp.toPx(), centre, style = Stroke(1.5.dp.toPx()))
    }
}
