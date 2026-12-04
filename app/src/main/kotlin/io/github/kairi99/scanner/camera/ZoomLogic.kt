// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The most the camera screen zooms in, whatever the lens allows. */
const val MAX_ZOOM = 4f

/** The pill is shown only when the camera can zoom in at all. */
fun canZoom(maxRatio: Float) = maxRatio > 1.01f

/** A requested zoom ratio kept inside what the camera allows and [MAX_ZOOM]. */
fun clampZoom(ratio: Float, minRatio: Float, maxRatio: Float): Float {
    val hi = minOf(maxRatio, MAX_ZOOM).coerceAtLeast(minRatio)
    return ratio.coerceIn(minRatio, hi)
}

/** The pill's tap: 1x goes to 2x (or the camera's maximum when lower), anything zoomed in goes back to 1x. */
fun toggleZoom(current: Float, maxRatio: Float): Float = if (current >= 1.5f) 1f else minOf(2f, maxRatio).coerceAtLeast(1f)

/** "1", "2" or "1.6" (one decimal, the phone's decimal separator). */
fun zoomNumber(ratio: Float, locale: Locale = Locale.getDefault()): String {
    val tenths = (ratio * 10).roundToInt()
    return if (tenths % 10 == 0) (tenths / 10).toString() else String.format(locale, "%.1f", tenths / 10f)
}

/** The pill's text: the number and a times sign. */
fun formatZoom(ratio: Float, locale: Locale = Locale.getDefault()) = zoomNumber(ratio, locale) + "×"

/** True when [a] and [b] differ enough to be worth sending to the camera. */
fun zoomChanged(a: Float, b: Float) = abs(a - b) > 0.005f
