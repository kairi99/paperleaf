/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
// Modified for this project in 2026: package renamed.
package io.github.kairi99.scanner.imaging.quad

import org.opencv.core.Point
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
Instead of detecting corners (like Douglas-Peucker), this algorithm detects
the four dominant sides of the document by segmenting the contour according
to stable edge orientations, then fits lines and intersects them to
reconstruct the quadrilateral.
*/
fun findQuadFromContourOrientation(
    contour: List<Point>,
    smoothWindow: Int = 5,
    maxAngleVar: Double = Math.toRadians(5.0),
    mergeAngle: Double = Math.toRadians(7.0),
    minSideLengthRatio: Double = 0.03,
    frameWidth: Double = 0.0,
    frameHeight: Double = 0.0,
): List<Point>? {

    if (contour.size < 20) return null

    val angles = computeSmoothedAngles(contour, smoothWindow)

    val perimeter = contour.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum()

    val minLength = perimeter * minSideLengthRatio
    val segments = extractSegments(contour, angles, maxAngleVar, minLength)
    val mergedSegments = mergeSegments(segments, mergeAngle)
    val dominantSegments = selectDominantSegments(
        mergedSegments,
        maxCount = 4,
        minAngleSeparation = Math.toRadians(25.0)
    )

    val canUseFrame = frameWidth > 0 && frameHeight > 0
    if (dominantSegments.size != 4 && !(dominantSegments.size == 3 && canUseFrame)) return null

    fun points(it: ContourSegment) = if (it.start < it.end)
        contour.subList(it.start, it.end)
    else
        contour.subList(it.start, contour.size) + contour.subList(0, it.end)
    val lines = dominantSegments.map { fitLine(points(it)) }
    if (dominantSegments.size == 3) return closeWithFrameBorder(contour, dominantSegments, lines, frameWidth, frameHeight)

    val corners = mutableListOf<Point>()
    for (i in 0 until 4) {
        val p = intersectLines(lines[i], lines[(i + 1) % 4])
            ?: return null
        corners += p
    }
    return corners
}

/**
 * Three dominant sides and a page that leaves the frame: the fourth side is a border of the frame. It is the one
 * nearest to the stretch of contour between the two sides that are not joined by a corner (the largest gap).
 * Null if no border gives a convex quad whose corners are at most 5% outside the frame.
 */
private fun closeWithFrameBorder(
    contour: List<Point>, segs: List<ContourSegment>, lines: List<Line>, fw: Double, fh: Double,
): List<Point>? {
    val n = contour.size
    // contour length from the end of one side to the start of the next one (cyclic order)
    fun gap(i: Int): Double {
        val a = segs[i].end
        val b = segs[(i + 1) % 3].start
        var len = 0.0
        var k = a
        while (k != b) { val j = (k + 1) % n; len += hypot(contour[j].x - contour[k].x, contour[j].y - contour[k].y); k = j }
        return len
    }
    val gi = (0 until 3).maxByOrNull { gap(it) } ?: return null
    val first = (gi + 1) % 3
    val order = listOf(first, (first + 1) % 3, (first + 2) % 3)
    val l1 = lines[order[0]]
    val l2 = lines[order[1]]
    val l3 = lines[order[2]]
    val gapPts = ArrayList<Point>()
    var k = segs[order[2]].end
    while (k != segs[order[0]].start) { gapPts += contour[k]; k = (k + 1) % n }
    val mx = 0.05 * fw
    val my = 0.05 * fh
    val borders = listOf(
        Line(Point(0.0, 0.0), Point(0.0, 1.0)) to { p: Point -> p.x },
        Line(Point(fw, 0.0), Point(0.0, 1.0)) to { p: Point -> fw - p.x },
        Line(Point(0.0, 0.0), Point(1.0, 0.0)) to { p: Point -> p.y },
        Line(Point(0.0, fh), Point(1.0, 0.0)) to { p: Point -> fh - p.y },
    )
    val a12 = intersectLines(l1, l2) ?: return null
    val a23 = intersectLines(l2, l3) ?: return null
    var best: List<Point>? = null
    var bestDist = Double.MAX_VALUE
    for ((border, dist) in borders) {
        if (angleBetweenLines(border, l1) < Math.toRadians(25.0) || angleBetweenLines(border, l3) < Math.toRadians(25.0)) continue
        val p0 = intersectLines(border, l1) ?: continue
        val p3 = intersectLines(l3, border) ?: continue
        val quad = listOf(p0, a12, a23, p3)
        if (quad.any { it.x < -mx || it.x > fw + mx || it.y < -my || it.y > fh + my } || !isConvexQuad(quad)) continue
        val d = if (gapPts.isEmpty()) dist(p0) + dist(p3) else gapPts.map(dist).average()
        if (d < bestDist) { bestDist = d; best = quad }
    }
    return best
}

private fun angleBetweenLines(a: Line, b: Line): Double {
    val d = abs(normalizeAngle(atan2(a.d.y, a.d.x) - atan2(b.d.y, b.d.x)))
    return minOf(d, Math.PI - d)
}

private fun isConvexQuad(p: List<Point>): Boolean {
    var sign = 0.0
    for (i in 0 until 4) {
        val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
        val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        if (cross == 0.0) return false
        if (sign == 0.0) sign = cross else if (cross * sign < 0) return false
    }
    return true
}

private fun normalizeAngle(a: Double): Double {
    var x = a
    while (x <= -Math.PI) x += 2 * Math.PI
    while (x > Math.PI) x -= 2 * Math.PI
    return x
}

private fun angleDiff(a: Double, b: Double): Double =
    abs(normalizeAngle(a - b))

private data class Line(
    val p: Point,
    val d: Point
)

private fun fitLine(points: List<Point>): Line {
    val cx = points.map { it.x }.average()
    val cy = points.map { it.y }.average()

    var xx = 0.0
    var xy = 0.0
    var yy = 0.0

    for (p in points) {
        val dx = p.x - cx
        val dy = p.y - cy
        xx += dx * dx
        xy += dx * dy
        yy += dy * dy
    }

    val theta = 0.5 * atan2(2 * xy, xx - yy)
    val dir = Point(cos(theta), sin(theta))

    return Line(Point(cx, cy), dir)
}

private fun intersectLines(l1: Line, l2: Line): Point? {
    val x1 = l1.p.x
    val y1 = l1.p.y
    val x2 = x1 + l1.d.x
    val y2 = y1 + l1.d.y

    val x3 = l2.p.x
    val y3 = l2.p.y
    val x4 = x3 + l2.d.x
    val y4 = y3 + l2.d.y

    val denom = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
    if (abs(denom) < 1e-6) return null

    val px =
        ((x1*y2 - y1*x2)*(x3 - x4) - (x1 - x2)*(x3*y4 - y3*x4)) / denom
    val py =
        ((x1*y2 - y1*x2)*(y3 - y4) - (y1 - y2)*(x3*y4 - y3*x4)) / denom

    return Point(px, py)
}

private data class ContourSegment(
    val start: Int,
    val end: Int,
    val angle: Double,
    val length: Double
)

private fun extractSegments(
    contour: List<Point>,
    angles: DoubleArray,
    maxAngleVar: Double,
    minLength: Double
): List<ContourSegment> {

    val n = contour.size
    val result = mutableListOf<ContourSegment>()

    val startIndex = findBestStartIndex(angles)

    var start = startIndex
    var refAngle = angles[startIndex]

    fun segmentLength(s: Int, e: Int): Double {
        var len = 0.0
        var i = s
        while (i != e) {
            val j = (i + 1) % n
            len += hypot(
                contour[j].x - contour[i].x,
                contour[j].y - contour[i].y
            )
            i = j
        }
        return len
    }

    var steps = 1
    while (steps <= n) {
        val idx = (startIndex + steps) % n

        if (steps < n && angleDiff(angles[idx], refAngle) < maxAngleVar) {
            refAngle = angleMean(refAngle, angles[idx])
        } else {
            val len = segmentLength(start, idx)
            if (len >= minLength) {
                result += ContourSegment(start, idx, refAngle, len)
            }
            start = idx
            refAngle = angles[idx]
        }

        steps++
    }

    return result
}

private fun findBestStartIndex(angles: DoubleArray): Int {
    val n = angles.size
    var bestIndex = 0
    var bestDelta = 0.0

    for (i in 0 until n) {
        val j = (i + 1) % n
        val d = angleDiff(angles[i], angles[j])
        if (d > bestDelta) {
            bestDelta = d
            bestIndex = j
        }
    }
    return bestIndex
}

private fun angleMean(a: Double, b: Double): Double {
    val x = cos(a) + cos(b)
    val y = sin(a) + sin(b)
    return atan2(y, x)
}

private fun computeSmoothedAngles(
    contour: List<Point>,
    window: Int
): DoubleArray {
    val n = contour.size

    // --- Step 1: raw angles ---
    val angles = DoubleArray(n)
    for (i in 0 until n) {
        val p0 = contour[(i - 1 + n) % n]
        val p1 = contour[(i + 1) % n]
        angles[i] = atan2(p1.y - p0.y, p1.x - p0.x)
    }

    // --- Step 2: precompute cos/sin ---
    val cosA = DoubleArray(n)
    val sinA = DoubleArray(n)
    for (i in 0 until n) {
        cosA[i] = cos(angles[i])
        sinA[i] = sin(angles[i])
    }

    // --- Step 3: sliding window smoothing ---
    val smooth = DoubleArray(n)

    var sx = 0.0
    var sy = 0.0

    // initial window centered on index 0
    for (k in -window..window) {
        val idx = (k + n) % n
        sx += cosA[idx]
        sy += sinA[idx]
    }

    smooth[0] = atan2(sy, sx)

    for (i in 1 until n) {
        val outIdx = (i - window - 1 + n) % n
        val inIdx  = (i + window) % n
        sx -= cosA[outIdx]
        sy -= sinA[outIdx]
        sx += cosA[inIdx]
        sy += sinA[inIdx]
        smooth[i] = atan2(sy, sx)
    }
    return smooth
}

private fun mergeSegments(
    segments: List<ContourSegment>,
    angleThreshold: Double
): List<ContourSegment> {
    if (segments.isEmpty()) return emptyList()
    if (segments.size <= 4) return segments

    val merged = mutableListOf<ContourSegment>()
    var cur = segments[0]

    for (i in 1 until segments.size) {
        val p = segments[i]
        if (angleDiff(p.angle, cur.angle) < angleThreshold) {
            cur = ContourSegment(
                cur.start,
                p.end,
                angleMean(cur.angle, p.angle),
                cur.length + p.length
            )
        } else {
            merged += cur
            cur = p
        }
    }
    merged += cur
    return merged
}

private fun selectDominantSegments(
    segments: List<ContourSegment>,
    maxCount: Int,
    minAngleSeparation: Double
): List<ContourSegment> {

    val sorted = segments.sortedByDescending { it.length }
    val selected = mutableListOf<ContourSegment>()

    for (p in sorted) {
        val tooClose = selected.any { s ->
            angleDiff(p.angle, s.angle) < minAngleSeparation
        }

        if (!tooClose) {
            selected += p
            if (selected.size == maxCount) break
        }
    }

    return selected.sortedBy { it.start }
}
