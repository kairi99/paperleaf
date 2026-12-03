// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.edit.DialogAction
import io.github.kairi99.scanner.settings.Header
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.GroupedList
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole

internal val INK_BLACK = Color(0xFF17181C) // mockup: Black ink dot
internal val INK_BLUE = Color(0xFF1B55C9) // mockup: Blue ink dot
internal fun inkColor(ink: Ink) = if (ink == Ink.BLUE) INK_BLUE else INK_BLACK

/** Quadratic smoothing: each point is a control point and the lines end at the midpoints between points. */
internal fun smoothedPath(points: List<Double>, w: Float, h: Float): Path {
    val p = Path()
    val n = points.size / 2
    fun at(i: Int) = Offset(points[2 * i].toFloat() * w, points[2 * i + 1].toFloat() * h)
    if (n == 0) return p
    p.moveTo(at(0).x, at(0).y)
    for (i in 1 until n) { val a = at(i - 1); val b = at(i); p.quadraticTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2) }
    at(n - 1).let { p.lineTo(it.x, it.y) }
    return p
}

internal fun DrawScope.drawSignature(strokes: List<List<Double>>, color: Color, widthPx: Float) {
    strokes.forEach { pts ->
        if (pts.size == 2) drawCircle(color, widthPx / 2, Offset(pts[0].toFloat() * size.width, pts[1].toFloat() * size.height))
        else drawPath(smoothedPath(pts, size.width, size.height), color, style = Stroke(widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Signatures (mockup 13): up to 3 saved signatures with Delete, and Add signature. */
@Composable
fun SignaturesScreen(vm: SignaturesViewModel, onAdd: () -> Unit, onBack: () -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    val c = Clear.colors
    Column(Modifier.fillMaxSize().background(c.background).safeDrawingPadding()) {
        Header(stringResource(R.string.signatures_title), onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = ClearSpacing.l).padding(top = ClearSpacing.l)) {
            if (vm.list.isNotEmpty()) GroupedList {
                vm.list.forEachIndexed { i, s ->
                    Column {
                        if (i > 0) Box(Modifier.padding(start = ClearSpacing.l).fillMaxWidth().height(1.dp).background(c.separator))
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(start = ClearSpacing.l, end = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The thumbnail is always white paper with the signature's own ink, in both themes (mockup .sgt).
                            Canvas(
                                Modifier.size(148.dp, 56.dp).clip(ClearShapes.Thumb).background(Color.White).border(1.dp, c.separator, ClearShapes.Thumb)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .semantics { contentDescription = "" },
                            ) { drawSignature(s.strokes.map { it.points }, inkColor(s.ink), 2.dp.toPx()) }
                            IconButton48(ClearIcons.Trash, stringResource(R.string.signature_delete), { vm.requestDelete(s.id) }, role = IconRole.Danger)
                        }
                    }
                }
            }
            ClearText(
                stringResource(R.string.signatures_footer, vm.list.size, MAX_SIGNATURES),
                Modifier.fillMaxWidth().padding(start = ClearSpacing.xs, end = ClearSpacing.xs, top = ClearSpacing.m),
                style = Clear.type.footnote, role = TextRole.Secondary, textAlign = TextAlign.Center,
            )
            if (vm.failed) ClearText(stringResource(R.string.signature_failed), Modifier.padding(top = ClearSpacing.m), role = TextRole.Danger, textAlign = TextAlign.Center)
        }
        PrimaryButton(
            stringResource(R.string.signatures_add), onAdd, Modifier.fillMaxWidth().padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.m),
            enabled = vm.list.size < MAX_SIGNATURES, icon = ClearIcons.Plus,
        )
    }
    vm.askRemoveFrom?.let { n ->
        AlertDialog(
            onDismissRequest = vm::dismissDelete, containerColor = c.sheet,
            title = { ClearText(pluralStringResource(R.plurals.signature_remove_title, n, n), style = Clear.type.title) },
            text = { ClearText(stringResource(R.string.signature_remove_message), role = TextRole.Secondary) },
            confirmButton = { DialogAction(R.string.action_delete, TextRole.Danger, vm::confirmDelete) },
            dismissButton = { DialogAction(R.string.action_cancel, TextRole.Accent, vm::dismissDelete) },
        )
    }
}
