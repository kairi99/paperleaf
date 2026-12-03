// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

class ClearIconsTest {
    /** Bounding box (minX, minY, maxX, maxY) of the path's geometry, without stroke width. Handles the commands the icons use. */
    private fun bounds(icon: ImageVector): DoubleArray {
        val b = doubleArrayOf(1e9, 1e9, -1e9, -1e9)
        fun add(x: Double, y: Double) { b[0] = min(b[0], x); b[1] = min(b[1], y); b[2] = max(b[2], x); b[3] = max(b[3], y) }
        fun paths(g: VectorGroup): List<VectorPath> = g.flatMap { if (it is VectorGroup) paths(it) else listOf(it as VectorPath) }
        for (p in paths(icon.root)) {
            var x = 0.0; var y = 0.0; var sx = 0.0; var sy = 0.0
            for (n in p.pathData) when (n) {
                is PathNode.MoveTo -> { x = n.x.toDouble(); y = n.y.toDouble(); sx = x; sy = y; add(x, y) }
                is PathNode.RelativeMoveTo -> { x += n.dx; y += n.dy; sx = x; sy = y; add(x, y) }
                is PathNode.LineTo -> { x = n.x.toDouble(); y = n.y.toDouble(); add(x, y) }
                is PathNode.RelativeLineTo -> { x += n.dx; y += n.dy; add(x, y) }
                is PathNode.HorizontalTo -> { x = n.x.toDouble(); add(x, y) }
                is PathNode.RelativeHorizontalTo -> { x += n.dx; add(x, y) }
                is PathNode.VerticalTo -> { y = n.y.toDouble(); add(x, y) }
                is PathNode.RelativeVerticalTo -> { y += n.dy; add(x, y) }
                is PathNode.ArcTo -> { arc(x, y, n.horizontalEllipseRadius.toDouble(), n.verticalEllipseRadius.toDouble(), n.isMoreThanHalf, n.isPositiveArc, n.arcStartX.toDouble(), n.arcStartY.toDouble(), ::add); x = n.arcStartX.toDouble(); y = n.arcStartY.toDouble() }
                is PathNode.RelativeArcTo -> { val ex = x + n.arcStartDx; val ey = y + n.arcStartDy; arc(x, y, n.horizontalEllipseRadius.toDouble(), n.verticalEllipseRadius.toDouble(), n.isMoreThanHalf, n.isPositiveArc, ex, ey, ::add); x = ex; y = ey }
                PathNode.Close -> { x = sx; y = sy }
                else -> error("unsupported path command $n")
            }
        }
        return b
    }

    // SVG endpoint-to-centre arc conversion (circular arcs, no rotation), sampled: the box only needs the extremes.
    private fun arc(x1: Double, y1: Double, rx0: Double, ry0: Double, large: Boolean, sweep: Boolean, x2: Double, y2: Double, add: (Double, Double) -> Unit) {
        add(x2, y2)
        var r = abs(rx0)
        val dx = (x1 - x2) / 2; val dy = (y1 - y2) / 2
        val d2 = dx * dx + dy * dy
        if (d2 == 0.0) return
        if (r * r < d2) r = sqrt(d2)
        val f = sqrt(max(0.0, (r * r - d2) / d2)) * (if (large == sweep) -1 else 1)
        val cx = (x1 + x2) / 2 + f * dy; val cy = (y1 + y2) / 2 - f * dx
        val a1 = atan2(y1 - cy, x1 - cx)
        var da = atan2(y2 - cy, x2 - cx) - a1
        if (sweep && da < 0) da += 2 * Math.PI
        if (!sweep && da > 0) da -= 2 * Math.PI
        for (i in 0..90) { val a = a1 + da * i / 90; add(cx + r * cos(a), cy + r * sin(a)) }
    }

    private fun centre(icon: ImageVector): Pair<Double, Double> = bounds(icon).let { (it[0] + it[2]) / 2 to (it[1] + it[3]) / 2 }

    /** Icons drawn to be symmetric about the middle of the 24 box: their bounding box must be centred there. */
    @Test fun symmetricIconsAreCentred() {
        val symmetric = mapOf(
            "Settings" to ClearIcons.Settings, "Sun" to ClearIcons.Sun, "Plus" to ClearIcons.Plus, "Close" to ClearIcons.Close,
            "Check" to ClearIcons.Check, "Search" to ClearIcons.Search, "Scan" to ClearIcons.Scan, "Camera" to ClearIcons.Camera,
            "Photos" to ClearIcons.Photos, "Reset" to ClearIcons.Reset, "Reorder" to ClearIcons.Reorder, "Trash" to ClearIcons.Trash, "More" to ClearIcons.More,
            "Phone" to ClearIcons.Phone, "Crop" to ClearIcons.Crop,
        )
        val off = symmetric.mapNotNull { (name, icon) ->
            val (cx, cy) = centre(icon)
            println("ICON $name centre %.2f, %.2f".format(cx, cy))
            if (abs(cx - 12) > 0.25 || abs(cy - 12) > 0.25) "$name (%.2f, %.2f)".format(cx, cy) else null
        }
        assertThat(off).describedAs("icons whose centre is not within 0.25 of (12, 12)").isEmpty()
    }
}
