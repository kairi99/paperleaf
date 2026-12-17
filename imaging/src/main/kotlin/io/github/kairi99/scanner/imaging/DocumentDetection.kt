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
package io.github.kairi99.scanner.imaging

import io.github.kairi99.scanner.imaging.quad.findQuadFromContourOrientation
import io.github.kairi99.scanner.imaging.quad.minAreaRect
import io.github.kairi99.scanner.imaging.quad.refineCorners
import io.github.kairi99.scanner.imaging.quad.refineQuadToProbabilityMap
import io.github.kairi99.scanner.imaging.quad.scoreQuadAgainstProbmap
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.sqrt

interface Mask {
    val width: Int
    val height: Int
    /** Binary mask (0 or 255), 8-bit, one channel. */
    fun toMat(): Mat
    /** The model's probabilities as 8-bit (round(p * 255)). Masks that only know the binary form return it. */
    fun toProbabilityMat(): Mat = toMat()
}

enum class Mode {
    CAPTURE, IMPORT, LIVE_ANALYSIS
}

/**
 * Level of the model's probability map at which the page edge is placed. On generated scenes the model's 0.5
 * contour lies about 0.55 mask px outside the true edge and the 0.9 contour is unbiased (docs/detection-baseline.md).
 */
const val EDGE_LEVEL = 0.9

/** Half a mask pixel: contour indices are pixel centres, the quad is in continuous coordinates (edges at integers). */
private const val HALF_PIXEL = 0.5

/**
 * Finds the page outline from the model's probabilities ([Mask.toProbabilityMat]); the quad is in mask pixels with
 * the origin at the top-left corner of the first pixel (so x / mask.width is the fraction of the frame).
 * LIVE finds the outline on the soft map, CAPTURE searches its 7 thresholds on the binary mask as before; both then
 * move each side onto the [EDGE_LEVEL] contour with sub-pixel precision.
 * With [gray] (8-bit luma of the frame, any resolution with the frame's ratio) every side is then snapped to the
 * paper's real edge in the image where one is found (quad/EdgeRefinement.kt); without it that step is skipped.
 */
fun detectDocumentQuad(mask: Mask, originalSize: ImageSize, mode: Mode, gray: Mat? = null): Quad? {
    val soft = mask.toProbabilityMat()
    val capture = mode == Mode.CAPTURE
    val searchMat = if (capture) mask.toMat() else soft
    val thresholds = if (capture) CAPTURE_THRESHOLDS else listOf(LIVE_THRESHOLD)
    val size = ImageSize(mask.width, mask.height)
    // A page touching or leaving the frame: corners a little outside are clamped to it, not rejected
    var vertices = findQuadFromOrientationWithAdaptiveThreshold(searchMat, originalSize, thresholds, HALF_PIXEL, FRAME_PAD, threeSidesFallback = !capture)
        ?.let { clampToFrame(it, size) }
    if (vertices != null) {
        val refined = refineQuadToProbabilityMap(vertices, soft, EDGE_LEVEL)?.let { clampToFrame(it, size) }
        if (refined != null) vertices = refined
    }
    if (vertices != null && gray != null && !gray.empty()) {
        val sx = gray.cols().toDouble() / mask.width
        val sy = gray.rows().toDouble() / mask.height
        val searchPx = EDGE_SEARCH_SHARE * minOf(gray.cols(), gray.rows())
        val snapped = refineCorners(gray, vertices.map { org.opencv.core.Point(it.x * sx, it.y * sy) }, searchPx)
        if (snapped != null) vertices = snapped.map { org.opencv.core.Point(it.x / sx, it.y / sy) }
    }
    var result = vertices?.map { Point(it.x, it.y) }

    if (result == null && capture) {
        // Fallback: bounding rectangle
        val biggest = biggestContour(searchMat)
        if (biggest != null) {
            val polygon = biggest.toList().map { Point(it.x + HALF_PIXEL, it.y + HALF_PIXEL) }
            // Same minimum as the scored search above: a smaller outline is not a page (a blob on a wall)
            result = minAreaRect(polygon, mask.width, mask.height)
                ?.takeIf { quadArea(it) >= MIN_QUAD_AREA_RATIO * mask.width * mask.height }
        }
    }
    return finishQuad(result, mask)
}

/** An outline under this share of the frame is not a page. */
private const val MIN_QUAD_AREA_RATIO = 0.02

private fun quadArea(q: List<Point>): Double =
    abs(q.indices.sumOf { i -> q[i].x * q[(i + 1) % q.size].y - q[(i + 1) % q.size].x * q[i].y }) / 2

/** Mask pixels of empty border added around the mask for the contour, so a page cut by the frame still has a closed outline. */
private const val FRAME_PAD = 3

/** Corners further outside the frame than this share of its size are not a page leaving the frame but a bad quad. */
const val MAX_OUTSIDE_SHARE = 0.05

/** [corners] clamped into the frame (0..width, 0..height), or null if one is more than [MAX_OUTSIDE_SHARE] outside. */
internal fun clampToFrame(corners: List<org.opencv.core.Point>, size: ImageSize): List<org.opencv.core.Point>? {
    val mx = MAX_OUTSIDE_SHARE * size.width
    val my = MAX_OUTSIDE_SHARE * size.height
    if (corners.any { it.x < -mx || it.x > size.width + mx || it.y < -my || it.y > size.height + my }) return null
    return corners.map { org.opencv.core.Point(it.x.coerceIn(0.0, size.width.toDouble()), it.y.coerceIn(0.0, size.height.toDouble())) }
}

/** How far (share of the short side of the image) a side may move to reach the paper's edge: 1.5%. */
private const val EDGE_SEARCH_SHARE = 0.015

/** LIVE threshold on the soft map: 0.8 beat 0.5, 0.7, 0.9 and multi-threshold picks on the harness (see docs/detection-baseline.md). */
private const val LIVE_THRESHOLD = 0.8

// Best thresholds on test dataset: {0.95=146, 0.85=39, 0.75=35, 0.90=8, 0.70=1, 0.35=1}
private val CAPTURE_THRESHOLDS = listOf(0.5, 0.7, 0.75, 0.8, 0.85, 0.9, 0.95)

private fun finishQuad(vertices: List<Point>?, mask: Mask): Quad? {
    val maskSize = ImageSize(mask.width, mask.height)
    return if (vertices?.size == 4 && vertices.all { isInsideImage(it, maskSize) })
        createQuad(vertices)
    else null
}

fun findQuadFromOrientationWithAdaptiveThreshold(
    maskMat: Mat, originalSize: ImageSize, thresholds: List<Double>, half: Double = 0.0, pad: Int = 0, threeSidesFallback: Boolean = false
): List<org.opencv.core.Point>? {
    val probmapU8 = Mat()
    val probmap = maskMat
    // 8-bit input is already 0..255 (scaling it would saturate every non-zero pixel); float input is 0..1
    if (probmap.type() == CvType.CV_8UC1) probmap.copyTo(probmapU8) else probmap.convertTo(probmapU8, CvType.CV_8U, 255.0)
    val probmapSmooth = Mat()
    Imgproc.GaussianBlur(probmapU8, probmapSmooth, Size(3.0, 3.0), 0.0)

    var bestQuad: List<org.opencv.core.Point>? = null
    var bestScore = 0.0
    // LIVE has no minAreaRect fallback: if no threshold gives four sides, a page that leaves the frame may have three
    // sides of its own and the frame border as the fourth
    for (threeSides in if (threeSidesFallback) listOf(false, true) else listOf(false)) {
        if (bestQuad != null) break
        for (thr in thresholds) {
            val bin = Mat()
            Imgproc.threshold(probmapSmooth, bin, thr * 255.0, 255.0, Imgproc.THRESH_BINARY)
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
            Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, kernel)
            val quad = findQuadFromOrientation(bin, originalSize, half, pad, threeSides)
            if (quad != null) {
                val probFloat = Mat()
                probmap.convertTo(probFloat, CvType.CV_32F)
                val score = scoreQuadAgainstProbmap(quad, probFloat, minQuadAreaRatio = MIN_QUAD_AREA_RATIO)
                if (score > bestScore) {
                    bestScore = score
                    bestQuad = quad
                }
            }
            bin.release()
        }
    }

    releaseAll(probmapSmooth, probmapU8)
    return bestQuad
}

fun isInsideImage(p: Point, imageSize: ImageSize): Boolean {
    return p.x >= 0 && p.x <= imageSize.width
       && p.y >= 0 && p.y <= imageSize.height
}

/**
 * [half]: added to the contour's pixel indices (0.5 puts them at the pixel centres of the continuous frame).
 * [pad]: pixels of empty border put around the mask first (Canny sees no edge at the image border, so a page cut by the
 * frame would have an open outline); the coordinates come back in the mask's own frame.
 * [threeSides]: accept three sides plus a border of the frame (a page leaving it) when there are not four sides.
 */
fun findQuadFromOrientation(maskMat: Mat, originalSize: ImageSize, half: Double = 0.0, pad: Int = 0, threeSides: Boolean = false): List<org.opencv.core.Point>? {
    val padded = if (pad > 0) Mat().also { Core.copyMakeBorder(maskMat, it, pad, pad, pad, pad, Core.BORDER_CONSTANT, org.opencv.core.Scalar(0.0)) } else maskMat
    val contour = biggestContour(padded)
    contour?:return null

    val scaleX = originalSize.width / maskMat.size().width
    val scaleY = originalSize.height / maskMat.size().height

    // The mask may have a different width/height ratio than the original image.
    // It's crucial for angles that the width/height ratio is the one of the original image.
    return findQuadFromContourOrientation(
        contour.toList().map { org.opencv.core.Point((it.x - pad + half) * scaleX, (it.y - pad + half) * scaleY) },
        // with a padded mask (new pipeline) a page that leaves the frame may have only three sides of its own
        frameWidth = if (threeSides) originalSize.width else 0.0,
        frameHeight = if (threeSides) originalSize.height else 0.0,
    )?.map { org.opencv.core.Point(it.x / scaleX, it.y / scaleY) }
}

fun biggestContour(mat: Mat): MatOfPoint? {
    val refinedMask = refineMask(mat)

    val blurred = Mat()
    Imgproc.GaussianBlur(refinedMask, blurred, Size(5.0, 5.0), 0.0)

    val edges = Mat()
    Imgproc.Canny(blurred, edges, 75.0, 200.0)

    val contours = mutableListOf<MatOfPoint>()
    val hierarchy = Mat()
    Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_NONE)

    var biggest: MatOfPoint? = null
    var maxArea = 0.0

    for (contour in contours) {
        val area = abs(Imgproc.contourArea(contour))
        if (area > maxArea) {
            maxArea = area
            biggest = contour
        }
    }
    return biggest
}

/**
 * Applies morphological operations to improve a document mask.
 */
fun refineMask(original: Mat): Mat {
    // Step 0: Ensure the mask is binary (just in case)
    val binaryMask = Mat()
    Imgproc.threshold(original, binaryMask, 128.0, 255.0, Imgproc.THRESH_BINARY)

    // Step 1: Closing (fills small holes)
    val kernelClose = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
    val closed = Mat()
    Imgproc.morphologyEx(binaryMask, closed, Imgproc.MORPH_CLOSE, kernelClose)

    // Step 2: Gentle opening (removes isolated noise)
    val kernelOpen = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
    val opened = Mat()
    Imgproc.morphologyEx(closed, opened, Imgproc.MORPH_OPEN, kernelOpen)

    return opened
}

fun extractDocument(
    inputMat: Mat,
    quad: Quad,
    rotationDegrees: Int,
    colorMode: ColorMode,
    autoColorMode: ColorMode,
    maxPixels: Long,
    opticalMeasures: OpticalMeasures? = null,
): Mat {
    val enhancement = { mat: Mat ->
        enhanceCapturedImage(mat, colorMode, autoColorMode, maxPixels)
    }
    return extractDocument(inputMat, quad, rotationDegrees, maxPixels, enhancement, opticalMeasures)
}

fun extractDocument(
    inputMat: Mat,
    quad: Quad,
    rotationDegrees: Int,
    maxPixels: Long,
    enhancement: (Mat) -> Mat,
    opticalMeasures: OpticalMeasures? = null,
): Mat {
    val estimatedDimensions = estimateRealDimensions(
        quad,
        inputMat.cols(),
        inputMat.rows(),
        opticalMeasures,
    ).snapToStandardFormat()
    val (targetWidth, targetHeight) = estimatedDimensions.toPixelDimensions(quad)
    val srcPoints = MatOfPoint2f(
        quad.topLeft.toCv(),
        quad.topRight.toCv(),
        quad.bottomRight.toCv(),
        quad.bottomLeft.toCv(),
    )
    val dstPoints = MatOfPoint2f(
        org.opencv.core.Point(0.0, 0.0),
        org.opencv.core.Point(targetWidth, 0.0),
        org.opencv.core.Point(targetWidth, targetHeight),
        org.opencv.core.Point(0.0, targetHeight)
    )
    val transform = Imgproc.getPerspectiveTransform(srcPoints, dstPoints)

    val warped = Mat()
    val outputSize = Size(targetWidth, targetHeight)
    Imgproc.warpPerspective(inputMat, warped, transform, outputSize)

    val resized = resizeForMaxPixels(warped, maxPixels.toDouble())
    val enhanced = enhancement(resized)
    val rotated = rotate(enhanced, rotationDegrees)

    releaseAll(warped, resized, enhanced)

    return rotated
}

fun EstimatedDimensions.toPixelDimensions(quad: Quad): Pair<Double, Double> {
    val w = (norm(quad.topLeft, quad.topRight) + norm(quad.bottomLeft, quad.bottomRight)) / 2
    val h = (norm(quad.topLeft, quad.bottomLeft) + norm(quad.topRight, quad.bottomRight)) / 2
    val projectedArea = w * h

    val ratio = aspectRatio
    val targetWidth = sqrt(projectedArea / ratio)
    val targetHeight = targetWidth * ratio
    return Pair(targetWidth, targetHeight)
}

fun rotate(input: Mat, degrees: Int): Mat {
    val output = Mat()
    when ((degrees % 360 + 360) % 360) {
        0 -> input.copyTo(output)
        90 -> Core.rotate(input, output, Core.ROTATE_90_CLOCKWISE)
        180 -> Core.rotate(input, output, Core.ROTATE_180)
        270 -> Core.rotate(input, output, Core.ROTATE_90_COUNTERCLOCKWISE)
        else -> throw IllegalArgumentException("Only 0, 90, 180, 270 degrees are supported")
    }
    return output
}

fun Point.toCv(): org.opencv.core.Point {
    return org.opencv.core.Point(x, y)
}

fun Size.toImageSize(): ImageSize {
    return ImageSize(width, height)
}
