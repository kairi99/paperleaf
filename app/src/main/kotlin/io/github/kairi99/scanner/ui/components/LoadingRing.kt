// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.IconRole
import kotlinx.coroutines.delay

/** Fast loads finish before this and never show a ring. */
const val LOADING_RING_DELAY_MS = 150L

/**
 * A small spinning ring, drawn only while it stays composed for more than [LOADING_RING_DELAY_MS]. Put it in the branch that
 * is loading, centred over the thing that loads. [backdrop] gives it a disc (use it over a picture). [announce] makes
 * TalkBack say "Loading" politely: only where the ring is the screen's main content. With animations off the ring stands still.
 */
@Composable
fun LoadingRing(modifier: Modifier = Modifier, size: Dp = 28.dp, backdrop: Boolean = false, announce: Boolean = false) {
    val visible by produceState(false) { delay(LOADING_RING_DELAY_MS); value = true }
    if (!visible) return
    val colour = Clear.colors.icon(IconRole.Accent)
    val label = stringResource(R.string.loading)
    val context = LocalContext.current
    val animate = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
    val angle = if (animate) {
        val t = rememberInfiniteTransition(label = "loading")
        t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle").value
    } else 0f
    val semantic = Modifier.semantics { contentDescription = label; if (announce) liveRegion = LiveRegionMode.Polite }
    val disc = if (backdrop) Modifier.clip(CircleShape).background(Clear.colors.statusPill).padding(6.dp) else Modifier
    val diameter = size
    Canvas(modifier.then(semantic).then(disc).size(size).rotate(angle)) {
        val w = diameter.toPx() / 10f
        drawArc(colour, 0f, 270f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
    }
}
