// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.kairi99.scanner.R

/** Inter 4.1 variable font (SIL OFL 1.1), one file, four weights. Sizes in sp so text follows the phone's text size. */
val Inter = FontFamily(
    listOf(400, 500, 600, 700).map {
        Font(R.font.inter_variable, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

private fun style(size: Int, line: Int, weight: Int, tracking: Float = 0f) = TextStyle(
    fontFamily = Inter, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.em,
)

/** Sizes from the mockup: home title 34/700, empty title 22/700, headline 17/600, body 16, subhead 15, footnote 13, caption 12. */
@Immutable
class ClearTypography(
    val largeTitle: TextStyle = style(34, 40, 700, -0.025f),
    val title: TextStyle = style(22, 28, 700, -0.01f),
    val headline: TextStyle = style(17, 22, 600),
    val body: TextStyle = style(16, 22, 400),
    val subhead: TextStyle = style(15, 20, 400),
    val footnote: TextStyle = style(13, 18, 400),
    val caption: TextStyle = style(12, 16, 500),
)

/** Corner radii from the mockup. */
object ClearShapes {
    val Field = RoundedCornerShape(14.dp)
    val Tile = RoundedCornerShape(16.dp)
    val Thumb = RoundedCornerShape(12.dp)
    val Card = RoundedCornerShape(20.dp)
    val Sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val SheetEnd = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
    val Pill = RoundedCornerShape(percent = 50)
}

/** Spacing steps from the mockup (4 dp grid). */
object ClearSpacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
}
