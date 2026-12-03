// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.extractDocument
import io.github.kairi99.scanner.imaging.norm
import io.github.kairi99.scanner.imaging.rotate

/**
 * Straightens one photo side and turns it clockwise by [rotation] (0, 90, 180 or 270; anything else throws
 * [IllegalArgumentException]). [uprightBgr] is the photo after its EXIF rotation, 8-bit BGR. [corners] are 8 relative
 * values (0 to 1) in `createQuad` order (top-left, top-right, bottom-right, bottom-left) of that upright photo; null,
 * a wrong count or corners that collapse mean the whole image. Returns a NEW Mat; the input is never changed or
 * released, and the caller releases both. No filter is applied here.
 */
fun renderSide(uprightBgr: org.opencv.core.Mat, corners: List<Double>?, rotation: Int): org.opencv.core.Mat {
    require(rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270) { "rotation must be 0, 90, 180 or 270: $rotation" }
    val w = uprightBgr.cols().toDouble()
    val h = uprightBgr.rows().toDouble()
    val c = corners?.takeIf { it.size == 8 && it.all(Double::isFinite) }
    val p = c?.let { (0 until 4).map { i -> Point(it[i * 2] * w, it[i * 2 + 1] * h) } }
    val usable = p != null &&
        (norm(p[0], p[1]) + norm(p[3], p[2])) / 2 >= 1.0 && (norm(p[0], p[3]) + norm(p[1], p[2])) / 2 >= 1.0
    if (!usable) return rotate(uprightBgr, rotation)
    // Same straightening as capture, so the page keeps its real proportions; no pixel limit and no enhancement here.
    return extractDocument(uprightBgr, Quad(p[0], p[1], p[2], p[3]), rotation, Long.MAX_VALUE, { it }, null)
}
