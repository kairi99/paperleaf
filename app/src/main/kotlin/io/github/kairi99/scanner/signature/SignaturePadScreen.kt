// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.settings.Header
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SegmentedControl
import io.github.kairi99.scanner.ui.components.SideBySideOrStacked
import io.github.kairi99.scanner.ui.components.TertiaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.TextRole
import io.github.kairi99.scanner.ui.components.ClearText

/** Draw signature (mockup 14): pad with a baseline, ink colour, Clear, Cancel and Save. Only the first finger draws. */
@Composable
fun SignaturePadScreen(vm: SignaturePadViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val c = Clear.colors
    LaunchedEffect(vm.saved) { if (vm.saved) onDone() }
    Column(Modifier.fillMaxSize().background(c.background).safeDrawingPadding()) {
        Header(stringResource(R.string.signature_draw_title), onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = ClearSpacing.l)) {
            val padDescription = stringResource(R.string.signature_pad_description)
            // Mockup .pad: 292 dp tall, 20 dp radius, always white paper (the ink colours are for white), 1.5 dp edge.
            Canvas(
                Modifier.padding(top = ClearSpacing.l).fillMaxWidth().height(292.dp).clip(ClearShapes.Card).background(Color.White)
                    .border(1.5.dp, c.edge, ClearShapes.Card).semantics { contentDescription = padDescription }
                    .onSizeChanged { if (it.height > 0) vm.aspect = it.width.toDouble() / it.height }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val w = size.width.toFloat(); val h = size.height.toFloat()
                            fun x(o: Offset) = (o.x / w).coerceIn(0f, 1f).toDouble()
                            fun y(o: Offset) = (o.y / h).coerceIn(0f, 1f).toDouble()
                            vm.begin(x(down.position), y(down.position))
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break // a second finger is ignored
                                if (!change.pressed) break
                                change.consume()
                                vm.extend(x(change.position), y(change.position))
                            }
                            vm.end()
                        }
                    },
            ) {
                val base = size.height * 0.7f
                drawLine(c.separator, Offset(size.width * 0.06f, base), Offset(size.width * 0.94f, base), 1.5.dp.toPx())
                drawSignature(vm.strokes.map { it.points } + listOf(vm.live.toList()).filter { it.isNotEmpty() }, inkColor(vm.ink), 3.dp.toPx())
            }
            ClearText(
                stringResource(R.string.signature_ink), Modifier.padding(top = ClearSpacing.l, start = ClearSpacing.xs, bottom = ClearSpacing.xs),
                style = Clear.type.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), role = TextRole.Secondary,
            )
            SegmentedControl(
                listOf(stringResource(R.string.signature_ink_black), stringResource(R.string.signature_ink_blue)), vm.ink.ordinal,
                { vm.ink = Ink.entries[it] }, Modifier.fillMaxWidth(),
            )
            TertiaryButton(stringResource(R.string.signature_clear), vm::clear, Modifier.padding(top = ClearSpacing.m), enabled = vm.strokes.isNotEmpty() || vm.live.isNotEmpty())
            if (vm.failed) ClearText(stringResource(R.string.signature_failed), Modifier.padding(top = ClearSpacing.m), role = TextRole.Danger)
        }
        SideBySideOrStacked(
            secondary = { SecondaryButton(stringResource(R.string.action_cancel), onBack, Modifier.fillMaxWidth()) },
            primary = { PrimaryButton(stringResource(R.string.action_save), vm::save, Modifier.fillMaxWidth(), enabled = vm.canSave) },
            modifier = Modifier.padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.m),
        )
    }
}
