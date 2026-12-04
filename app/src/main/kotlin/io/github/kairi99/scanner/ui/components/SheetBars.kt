// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import io.github.kairi99.scanner.ui.theme.Clear

/** Call inside a ModalBottomSheet: its own window gets a transparent nav bar (no light scrim) with icons that suit the sheet colour. */
@Composable
fun SheetBars() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val light = Clear.colors.sheet.luminance() > 0.5f
    SideEffect {
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = light
    }
}
