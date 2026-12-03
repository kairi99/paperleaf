// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Stroke icons with the path data and 1.75 stroke of the mockup's symbols.  */
object ClearIcons {
    private fun icon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in paths) addPath(
                pathData = addPathNodes(p), stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    private const val BOLT = "M13 3L5.5 13.5H11L10 21l7.5-10.5H12z"

    val Photos = icon("Photos", "M6.5 4.5h11A3 3 0 0 1 20.5 7.5v9a3 3 0 0 1-3 3h-11a3 3 0 0 1-3-3v-9a3 3 0 0 1 3-3z", "M10.6 10a1.6 1.6 0 1 1-3.2 0 1.6 1.6 0 0 1 3.2 0z", "M4 17l5-4.5 4 3.5 3-2.5 4 3.5")
    val Text = icon("Text", "M5 6.5V5h14v1.5M12 5v14M9 19h6")
    val Info = icon("Info", "M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0z", "M12 11v5.5M12 7.8v.2")
    val Reset = icon("Reset", "M4.5 12a7.5 7.5 0 1 0 2.3-5.4M4.5 4v4.5H9")
    val Close = icon("Close", "M6 6l12 12M18 6L6 18")
    val Back = icon("Back", "M15 5l-7 7 7 7")
    val Chevron = icon("Chevron", "M9 5l7 7-7 7")
    val Rotate = icon("Rotate", "M19.5 12a7.5 7.5 0 1 1-2.3-5.4", "M18 3.5v4h-4")
    val Camera = icon("Camera", "M3 8h4l2-3h6l2 3h4v11H3z", "M12 17a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z")
    val Crop = icon("Crop", "M6 2v14a2 2 0 0 0 2 2h14", "M18 22V8a2 2 0 0 0-2-2H2")
    val Plus = icon("Plus", "M12 5v14M5 12h14")
    val Reorder = icon("Reorder", "M8 8l4-4 4 4M8 16l4 4 4-4M12 4v16")
    val Trash = icon("Trash", "M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1-13M10 11v6M14 11v6")
    val More = icon("More", "M5.5 12h.01M12 12h.01M18.5 12h.01") // round caps make the dots
    val Check = icon("Check", "M5 12.5l4.5 4.5L19 7.5")
    val Scan = icon(
        "Scan",
        "M4 8V6.5A2.5 2.5 0 0 1 6.5 4H8M16 4h1.5A2.5 2.5 0 0 1 20 6.5V8M20 16v1.5a2.5 2.5 0 0 1-2.5 2.5H16M8 20H6.5A2.5 2.5 0 0 1 4 17.5V16M4 12h16",
    )
    val Copy = icon("Copy", "M11 8.5h6a2.5 2.5 0 0 1 2.5 2.5v6a2.5 2.5 0 0 1-2.5 2.5h-6A2.5 2.5 0 0 1 8.5 17v-6A2.5 2.5 0 0 1 11 8.5z", "M15.5 8.5V6.5A2 2 0 0 0 13.5 4.5h-7a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h2")
    val Globe = icon("Globe", "M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0z", "M3.5 12h17M12 3.5c2.8 2.6 2.8 14.4 0 17M12 3.5c-2.8 2.6-2.8 14.4 0 17")
    val Pencil = icon("Pencil", "M4 20h4L19 9l-4-4L4 16z", "M13.5 6.5l4 4")
    val Search = icon("Search", "M17 10.5a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0z", "M15.5 15.5l4.5 4.5")
    val Settings = icon(
        "Settings", "M15.2 12a3.2 3.2 0 1 1-6.4 0 3.2 3.2 0 0 1 6.4 0z",
        "M13.81 6.07L13.39 4.12H10.61L10.19 6.07L7.77 7.47L5.87 6.86L4.48 9.26L5.96 10.61V13.39L4.48 14.74L5.87 17.14L7.77 16.53L10.19 17.93L10.61 19.88H13.39L13.81 17.93L16.23 16.53L18.13 17.14L19.52 14.74L18.04 13.39V10.61L19.52 9.26L18.13 6.86L16.23 7.47z",
    )
    val Phone = icon("Phone", "M9 3h6a2.5 2.5 0 0 1 2.5 2.5v13A2.5 2.5 0 0 1 15 21H9a2.5 2.5 0 0 1-2.5-2.5v-13A2.5 2.5 0 0 1 9 3z", "M10.5 18h3")
    val Sun = icon(
        "Sun", "M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0z",
        "M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6L7 7M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4",
    )
    val Sign = icon("Sign", "M4 20.5h6M14.5 4.5l5 5L8.5 20.5H4v-4.5z")
    val Left = icon("Left", "M19 12H5M11 6l-6 6 6 6")
    val Right = icon("Right", "M5 12h14M13 6l6 6-6 6")
    val Up = icon("Up", "M12 19V5M6 11l6-6 6 6")
    val Down = icon("Down", "M12 5v14M6 13l6 6 6-6")
    val Minus = icon("Minus", "M5 12h14")
    val Moon = icon("Moon", "M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z")
    val Export = icon("Export", "M12 15V3.5M8 7l4-4 4 4M5 12v6.5A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5V12")
    val File = icon("File", "M7 3.5h6.5L19 9v10a1.5 1.5 0 0 1-1.5 1.5h-10A1.5 1.5 0 0 1 6 19V5A1.5 1.5 0 0 1 7.5 3.5zM13.5 3.5V9H19")
    val Word = icon("Word", "M7 3.5h6.5L19 9v10a1.5 1.5 0 0 1-1.5 1.5h-10A1.5 1.5 0 0 1 6 19V5A1.5 1.5 0 0 1 7.5 3.5zM13.5 3.5V9H19", "M9 13l1.2 4 1.8-4 1.8 4 1.2-4")
    val Save = icon("Save", "M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19.5h14")
    val Share = icon("Share", "M8.8 12a2.3 2.3 0 1 1-4.6 0 2.3 2.3 0 0 1 4.6 0zM19.3 6a2.3 2.3 0 1 1-4.6 0 2.3 2.3 0 0 1 4.6 0zM19.3 18a2.3 2.3 0 1 1-4.6 0 2.3 2.3 0 0 1 4.6 0z", "M8.6 10.9l6.3-3.7M8.6 13.1l6.3 3.7")
    val FlashOn = icon("FlashOn", BOLT)
    val FlashOff = icon("FlashOff", BOLT, "M4 4l16 16") // the slash is ours; the mockup has only the plain bolt
}
