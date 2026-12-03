// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.createQuad
import kotlin.math.max

/**
 * Maps [point] (0-1, relative to a source image of [sourceWidth] x [sourceHeight] pixels, before rotation)
 * to view pixels. The image is rotated clockwise by [rotationDegrees] (0, 90, 180 or 270) to be upright,
 * then scaled to fill the view and centred (PreviewView FILL_CENTER), so parts may fall outside the view.
 */
fun mapToView(
    point: Point, sourceWidth: Int, sourceHeight: Int, rotationDegrees: Int, viewWidth: Int, viewHeight: Int
): Point {
    require(rotationDegrees in setOf(0, 90, 180, 270)) { "rotationDegrees must be 0, 90, 180 or 270: $rotationDegrees" }
    require(sourceWidth > 0 && sourceHeight > 0 && viewWidth > 0 && viewHeight > 0) {
        "sizes must be positive: source ${sourceWidth}x$sourceHeight, view ${viewWidth}x$viewHeight"
    }
    val (x, y) = point
    val (rx, ry) = when (rotationDegrees) {
        90 -> Point(1.0 - y, x)
        180 -> Point(1.0 - x, 1.0 - y)
        270 -> Point(y, 1.0 - x)
        else -> point
    }
    val swap = rotationDegrees == 90 || rotationDegrees == 270
    val w = (if (swap) sourceHeight else sourceWidth).toDouble()
    val h = (if (swap) sourceWidth else sourceHeight).toDouble()
    val scale = max(viewWidth / w, viewHeight / h)
    return Point(rx * w * scale + (viewWidth - w * scale) / 2, ry * h * scale + (viewHeight - h * scale) / 2)
}

/** Maps all four corners, then sorts them again because rotation changes which corner is the top left. */
fun mapQuadToView(
    quad: Quad, sourceWidth: Int, sourceHeight: Int, rotationDegrees: Int, viewWidth: Int, viewHeight: Int
): Quad = createQuad(
    listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        .map { mapToView(it, sourceWidth, sourceHeight, rotationDegrees, viewWidth, viewHeight) }
)
