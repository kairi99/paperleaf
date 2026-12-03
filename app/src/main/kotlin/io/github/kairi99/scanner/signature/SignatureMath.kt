// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import io.github.kairi99.scanner.storage.PlacedSignature
import io.github.kairi99.scanner.storage.StoredPage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Stroke width as a share of the drawn signature's width (the pad's 3 dp on a phone-wide pad). */
const val SIGNATURE_STROKE_RATIO = 0.009

/** Never thinner than this many pixels, so a small signature on a small image still shows. */
const val SIGNATURE_MIN_STROKE_PX = 1.5

/** Default width of a new signature, as a share of the page width, and how far it sits from the right and bottom edges. */
const val DEFAULT_SIGNATURE_WIDTH = 0.30
private const val DEFAULT_MARGIN = 0.05

/** Smallest width a signature can be sized to (share of the page width). */
const val MIN_SIGNATURE_WIDTH = 0.08

/** Buttons and TalkBack actions: a move is 2% of the page, a size change 10%. */
const val NUDGE_STEP = 0.02
const val SIZE_STEP = 0.10

fun inkArgb(ink: Ink): Int = if (ink == Ink.BLUE) 0xFF1B55C9.toInt() else 0xFF17181C.toInt()

/** True for x0, y0, x1, y1 that are finite, inside 0 to 1, with x0 < x1 and y0 < y1. */
fun validBox(b: List<Double>) = b.size == 4 && b.all { it.isFinite() && it in 0.0..1.0 } && b[0] < b[2] && b[1] < b[3]

/** A placed signature whose drawing is saved and whose box is valid. Anything else is skipped silently. */
fun resolveSignatures(page: StoredPage, saved: List<StoredSignature>): List<Pair<PlacedSignature, StoredSignature>> =
    page.signatures.mapNotNull { p ->
        val s = saved.firstOrNull { it.id == p.sigId }
        if (s != null && validBox(p.box) && s.aspect.isFinite() && s.aspect > 0) p to s else null
    }

/** One stroke in pixels (x, y pairs). */
class PxStroke(val points: FloatArray)

/** What to draw for one signature on a [pageW] x [pageH] image: strokes already fitted into the box keeping the pad's shape. */
class SignatureGeometry(val strokes: List<PxStroke>, val widthPx: Float, val argb: Int)

/** The i-th quadratic piece of a smoothed stroke ([p] is x, y pairs): control point = point i-1, end = midpoint of points i-1 and i. */
fun smoothingStep(p: FloatArray, i: Int): FloatArray =
    floatArrayOf(p[2 * i - 2], p[2 * i - 1], (p[2 * i - 2] + p[2 * i]) / 2, (p[2 * i - 1] + p[2 * i + 1]) / 2)

fun signatureGeometry(box: List<Double>, s: StoredSignature, pageW: Int, pageH: Int): SignatureGeometry {
    val bw = (box[2] - box[0]) * pageW; val bh = (box[3] - box[1]) * pageH
    val w = min(bw, bh * s.aspect); val h = w / s.aspect // fitted, same proportions as the pad
    val ox = box[0] * pageW + (bw - w) / 2; val oy = box[1] * pageH + (bh - h) / 2
    val strokes = s.strokes.map { st ->
        PxStroke(FloatArray(st.points.size) { i -> (if (i % 2 == 0) ox + st.points[i] * w else oy + st.points[i] * h).toFloat() })
    }
    return SignatureGeometry(strokes, max(SIGNATURE_MIN_STROKE_PX, SIGNATURE_STROKE_RATIO * w).toFloat(), inkArgb(s.ink))
}

/** A box turned 90 degrees clockwise with the page, so it stays on the same content (x, y becomes 1 - y, x). */
fun rotatedBoxClockwise(b: List<Double>): List<Double> = if (validBox(b)) listOf(1 - b[3], b[0], 1 - b[1], b[2]) else b

/** [pageAspect] is the page's width / height. The box's height share that keeps the signature's [sigAspect] at width share [w]. */
private fun heightFor(w: Double, sigAspect: Double, pageAspect: Double) = w * pageAspect / sigAspect

/** Moves the box by ([dx], [dy]) (page shares), stopping at the page edges. */
fun movedBox(b: List<Double>, dx: Double, dy: Double): List<Double> {
    val w = b[2] - b[0]; val h = b[3] - b[1]
    val x = (b[0] + dx).coerceIn(0.0, max(0.0, 1 - w)); val y = (b[1] + dy).coerceIn(0.0, max(0.0, 1 - h))
    return listOf(x, y, x + w, y + h)
}

/**
 * The box with its centre kept, its width scaled by [factor] and its shape made right for the signature ([sigAspect]) on a page
 * of [pageAspect]. The width stays between [MIN_SIGNATURE_WIDTH] and what fits the page, and the box ends inside the page.
 */
fun sizedBox(b: List<Double>, factor: Double, sigAspect: Double, pageAspect: Double): List<Double> {
    val maxW = min(1.0, 1 * sigAspect / pageAspect)
    val w = ((b[2] - b[0]) * factor).coerceIn(min(MIN_SIGNATURE_WIDTH, maxW), maxW)
    val h = heightFor(w, sigAspect, pageAspect)
    return movedBox(listOf(0.0, 0.0, w, h), (b[0] + b[2]) / 2 - w / 2, (b[1] + b[3]) / 2 - h / 2)
}

/** A new signature: [DEFAULT_SIGNATURE_WIDTH] of the page width, near the lower right. */
fun defaultBox(sigAspect: Double, pageAspect: Double): List<Double> {
    val w = min(DEFAULT_SIGNATURE_WIDTH, min(1.0, sigAspect / pageAspect))
    val h = heightFor(w, sigAspect, pageAspect)
    return movedBox(listOf(0.0, 0.0, w, h), 1 - DEFAULT_MARGIN - w, 1 - DEFAULT_MARGIN - h)
}

/** A saved box made valid and right-shaped for this page (a turned page or a new crop can leave it off). Falls back to the default. */
fun fittedBox(b: List<Double>, sigAspect: Double, pageAspect: Double): List<Double> =
    if (validBox(b)) sizedBox(b, 1.0, sigAspect, pageAspect) else defaultBox(sigAspect, pageAspect)

/** Corners of the box in the order top-left, top-right, bottom-right, bottom-left. */
enum class BoxCorner(val right: Boolean, val bottom: Boolean) { TL(false, false), TR(true, false), BR(true, true), BL(false, true) }

/**
 * Dragging [corner] to the page point ([px], [py]): the opposite corner stays, the shape stays, and the box never leaves the
 * page or gets narrower than [MIN_SIGNATURE_WIDTH].
 */
fun cornerDraggedBox(b: List<Double>, corner: BoxCorner, px: Double, py: Double, sigAspect: Double, pageAspect: Double): List<Double> {
    val ax = if (corner.right) b[0] else b[2]; val ay = if (corner.bottom) b[1] else b[3]
    val roomX = if (corner.right) 1 - ax else ax
    val roomY = if (corner.bottom) 1 - ay else ay
    val maxW = min(roomX, roomY * sigAspect / pageAspect)
    val wanted = max(abs(px - ax), abs(py - ay) * sigAspect / pageAspect)
    val w = wanted.coerceIn(min(MIN_SIGNATURE_WIDTH, maxW), maxW)
    val h = heightFor(w, sigAspect, pageAspect)
    val x0 = if (corner.right) ax else ax - w; val y0 = if (corner.bottom) ay else ay - h
    return listOf(x0, y0, x0 + w, y0 + h)
}
