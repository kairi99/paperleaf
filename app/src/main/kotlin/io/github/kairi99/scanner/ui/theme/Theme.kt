// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

internal val LocalClearColors = staticCompositionLocalOf { ClearColors.Light }
internal val LocalClearTypography = staticCompositionLocalOf { ClearTypography() }

object Clear {
    val colors: ClearColors @Composable @ReadOnlyComposable get() = LocalClearColors.current
    val type: ClearTypography @Composable @ReadOnlyComposable get() = LocalClearTypography.current
}

/** The Clear theme. MainActivity passes the dark/light choice from Settings. No dynamic colours. */
@Composable
fun PaperleafTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) ClearColors.Dark else ClearColors.Light
    val t = ClearTypography()
    // Material is only the engine under later screens (text fields, etc.); its look is replaced by our values.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accentFill, onPrimary = c.text(TextRole.OnAccent), background = c.background, onBackground = c.text(TextRole.Primary),
        surface = c.card, onSurface = c.text(TextRole.Primary), error = c.text(TextRole.Danger),
    )
    val material = Typography(bodyLarge = t.body, bodyMedium = t.subhead, labelLarge = t.headline, titleLarge = t.title, headlineMedium = t.largeTitle)
    CompositionLocalProvider(LocalClearColors provides c, LocalClearTypography provides t) {
        MaterialTheme(colorScheme = scheme, typography = material, content = content)
    }
}
