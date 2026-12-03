// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.filters

import io.github.kairi99.scanner.imaging.ColorMode
import io.github.kairi99.scanner.imaging.Mask
import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.imaging.autoColorMode
import io.github.kairi99.scanner.imaging.binarizeDocument
import io.github.kairi99.scanner.imaging.enhanceColorImage
import io.github.kairi99.scanner.imaging.enhanceGrayscaleImage
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Applies [filter] to a straightened page (8-bit, 3-channel BGR) and returns a NEW 8-bit BGR Mat of the same size.
 * The input is never changed or released; the caller releases both.
 */
fun applyFilter(straightenedBgr: Mat, filter: PageFilter): Mat = when (filter) {
    PageFilter.ORIGINAL -> straightenedBgr.clone()
    PageFilter.ENHANCE -> enhanceColorImage(straightenedBgr)
    PageFilter.GREYSCALE -> enhanceGrayscaleImage(straightenedBgr)
    PageFilter.BW -> blackAndWhite(straightenedBgr)
    PageFilter.LIGHTEN -> lighten(straightenedBgr)
    PageFilter.ECO -> eco(straightenedBgr)
}

/** Mean of `(255 - grey) / 255` over the page: 0 is blank white, 1 is solid black. */
fun estimatedInk(bgr: Mat): Double {
    val grey = Mat()
    try {
        Imgproc.cvtColor(bgr, grey, Imgproc.COLOR_BGR2GRAY)
        return (255.0 - Core.mean(grey).`val`[0]) / 255.0
    } finally {
        grey.release()
    }
}

// FairScan's colour detection wants the document mask and quad; the page is already straightened, so both are the whole frame.
private class FullMask(override val width: Int, override val height: Int) : Mask {
    override fun toMat(): Mat = Mat(height, width, CvType.CV_8UC1, Scalar(255.0))
}

private fun blackAndWhite(bgr: Mat): Mat {
    val w = bgr.cols().toDouble()
    val h = bgr.rows().toDouble()
    val quad = Quad(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
    val mode = autoColorMode(bgr, FullMask(bgr.cols(), bgr.rows()), quad)
    val binary = binarizeDocument(bgr, mode)
    try {
        val out = Mat()
        Imgproc.cvtColor(binary, out, Imgproc.COLOR_GRAY2BGR)
        return out
    } finally {
        binary.release()
    }
}

// LIGHTEN: B&W's contrast with colour kept. The lighting is estimated on Lab L with a large morphological close (it removes text
// and small pictures) plus a blur, and L is divided by it so the paper lands above 255 and saturates to white. A smooth steep
// S-curve (smoothstep) on that L then sends paper-light values to 255 and text-dark values to 0, like B&W but without a threshold,
// so photos stay continuous. Coloured pixels (stamps, logos, highlights, photos) skip the curve in proportion to their chroma.
// a and b are kept (a little stronger where there is colour); near-neutral ones snap to 0, so paper is pure white.
private const val LIGHTEN_PAPER = 0.85 // fraction of the estimated lighting that becomes 255
private const val LIGHTEN_ESTIMATE_PX = 256.0 // long side of the copy the lighting is estimated on
private const val LIGHTEN_MAX_GAIN = 4.0
private const val LIGHTEN_NEUTRAL_CHROMA = 6.0 // Lab chroma up to here is treated as grey ...
private const val LIGHTEN_COLOUR_CHROMA = 14.0 // ... and from here as colour; in between it fades
private const val LIGHTEN_SATURATION = 1.15
private const val LIGHTEN_CURVE_BLACK = 90.0 // flattened L at or below this goes to 0
private const val LIGHTEN_CURVE_WHITE = 200.0 // and at or above this to 255

private fun lighten(bgr: Mat): Mat {
    val lab = Mat()
    val channels = ArrayList<Mat>(3)
    val lf = Mat()
    val gain = Mat()
    val af = Mat()
    val bf = Mat()
    val chroma = Mat()
    val keep = Mat()
    val outF = Mat()
    val labOut = Mat()
    val merged = ArrayList<Mat>(3)
    try {
        Imgproc.cvtColor(bgr, lab, Imgproc.COLOR_BGR2Lab)
        Core.split(lab, channels)

        // The lighting is smooth, so it is estimated on a small copy (long side LIGHTEN_ESTIMATE_PX) and scaled back up:
        // the close and blur kernels keep the same share of the page but cost far less.
        val scale = min(1.0, LIGHTEN_ESTIMATE_PX / max(bgr.cols(), bgr.rows()))
        val small = Mat()
        try {
            val small8 = Mat()
            try {
                if (scale < 1.0) Imgproc.resize(channels[0], small8, Size(), scale, scale, Imgproc.INTER_AREA) else channels[0].copyTo(small8)
                small8.convertTo(small, CvType.CV_32F)
            } finally {
                small8.release()
            }
            val k = (max(small.cols(), small.rows()) / 4) or 1
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))
            try {
                Imgproc.morphologyEx(small, small, Imgproc.MORPH_CLOSE, kernel)
            } finally {
                kernel.release()
            }
            Imgproc.GaussianBlur(small, small, Size(k.toDouble(), k.toDouble()), k / 4.0)
            // gain = clamp(255 / (PAPER * light), 1, MAX), also made small; the flattened L saturates at 255
            Core.max(small, Scalar(1.0), small)
            Core.divide(255.0 / LIGHTEN_PAPER, small, small)
            Core.max(small, Scalar(1.0), small)
            Core.min(small, Scalar(LIGHTEN_MAX_GAIN), small)
            if (scale < 1.0) Imgproc.resize(small, gain, channels[0].size(), 0.0, 0.0, Imgproc.INTER_LINEAR) else small.copyTo(gain)
        } finally {
            small.release()
        }
        channels[0].convertTo(lf, CvType.CV_32F)
        Core.multiply(lf, gain, lf)
        Core.min(lf, Scalar(255.0), lf)

        // a, b as offsets from neutral; keep = how much of the colour stays (0 for grey, 1 for colour)
        channels[1].convertTo(af, CvType.CV_32F, 1.0, -128.0)
        channels[2].convertTo(bf, CvType.CV_32F, 1.0, -128.0)
        Core.magnitude(af, bf, chroma)
        chroma.convertTo(keep, CvType.CV_32F, 1.0 / (LIGHTEN_COLOUR_CHROMA - LIGHTEN_NEUTRAL_CHROMA), -LIGHTEN_NEUTRAL_CHROMA / (LIGHTEN_COLOUR_CHROMA - LIGHTEN_NEUTRAL_CHROMA))
        Core.min(keep, Scalar(1.0), keep)
        Core.max(keep, Scalar(0.0), keep)

        // curve = 255 * smoothstep(L), by table on the 8-bit L; L moves to it by (1 - keep): grey goes fully along the curve, colour stays
        val table = Mat(1, 256, CvType.CV_8U)
        val bytes = ByteArray(256) {
            val t = ((it - LIGHTEN_CURVE_BLACK) / (LIGHTEN_CURVE_WHITE - LIGHTEN_CURVE_BLACK)).coerceIn(0.0, 1.0)
            Math.round(255.0 * t * t * (3 - 2 * t)).toInt().toByte()
        }
        table.put(0, 0, bytes)
        val l8c = Mat(); val curve8 = Mat()
        try {
            lf.convertTo(l8c, CvType.CV_8U) // lf is already at most 255
            Core.LUT(l8c, table, curve8)
            curve8.convertTo(outF, CvType.CV_32F)
        } finally {
            table.release(); l8c.release(); curve8.release()
        }
        Core.subtract(lf, outF, lf)
        Core.multiply(lf, keep, lf)
        Core.add(lf, outF, lf)
        Core.multiply(keep, Scalar(LIGHTEN_SATURATION), keep)
        Core.multiply(af, keep, af); Core.add(af, Scalar(128.0), af)
        Core.multiply(bf, keep, bf); Core.add(bf, Scalar(128.0), bf)
        val l8 = Mat(); val a8 = Mat(); val b8 = Mat()
        merged.addAll(listOf(l8, a8, b8))
        lf.convertTo(l8, CvType.CV_8U) // saturates at 0 and 255
        af.convertTo(a8, CvType.CV_8U)
        bf.convertTo(b8, CvType.CV_8U)
        Core.merge(merged, labOut)
        val out = Mat()
        Imgproc.cvtColor(labOut, out, Imgproc.COLOR_Lab2BGR)
        return out
    } finally {
        listOf(lab, lf, gain, af, bf, chroma, keep, outF, labOut).forEach { it.release() }
        channels.forEach { it.release() }
        merged.forEach { it.release() }
    }
}

// ECO: FairScan's flattened grey page, dark tones compressed (black becomes 90), and solid areas lightened to save ink.
private const val ECO_BLACK = 90.0
private const val ECO_SOLID_LIFT = 0.6
private const val ECO_WHITE_FROM = 225.0
private const val ECO_WHITE_RAMP = 15.0

private fun eco(bgr: Mat): Mat {
    val grey3 = enhanceGrayscaleImage(bgr)
    val grey = Mat()
    val g = Mat()
    val local = Mat()
    val weight = Mat()
    val room = Mat()
    val outF = Mat()
    try {
        Imgproc.cvtColor(grey3, grey, Imgproc.COLOR_BGR2GRAY)
        grey.convertTo(g, CvType.CV_32F, (255.0 - ECO_BLACK) / 255.0, ECO_BLACK)
        // Local mean over about 4% of the page: text stays well above it, a big fill falls below it.
        val k = (max(bgr.cols(), bgr.rows()) / 25) or 1
        Imgproc.blur(g, local, Size(k.toDouble(), k.toDouble()))
        // weight 0 when the local mean is light (>= 190), 1 when it is dark (<= 130)
        local.convertTo(weight, CvType.CV_32F, -1.0 / 60.0, 190.0 / 60.0)
        Core.min(weight, Scalar(1.0), weight)
        Core.max(weight, Scalar(0.0), weight)
        g.convertTo(room, CvType.CV_32F, -1.0, 255.0)
        Core.multiply(room, weight, room, ECO_SOLID_LIFT)
        Core.add(g, room, outF)
        // Near-white paper becomes pure white: full lift from 225 up, a 15-level ramp below it so text edges stay smooth.
        outF.convertTo(local, CvType.CV_32F, 1.0 / ECO_WHITE_RAMP, -(ECO_WHITE_FROM - ECO_WHITE_RAMP) / ECO_WHITE_RAMP)
        Core.min(local, Scalar(1.0), local)
        Core.max(local, Scalar(0.0), local)
        outF.convertTo(room, CvType.CV_32F, -1.0, 255.0)
        Core.multiply(room, local, room)
        Core.add(outF, room, outF)
        val grey8 = Mat()
        try {
            outF.convertTo(grey8, CvType.CV_8U)
            val out = Mat()
            Imgproc.cvtColor(grey8, out, Imgproc.COLOR_GRAY2BGR)
            return out
        } finally {
            grey8.release()
        }
    } finally {
        listOf(grey3, grey, g, local, weight, room, outF).forEach { it.release() }
    }
}
