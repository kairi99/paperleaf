// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import android.graphics.Color
import io.github.kairi99.scanner.settings.isDark
import io.github.kairi99.scanner.locale.withAppLanguage
import io.github.kairi99.scanner.nav.AppNav
import io.github.kairi99.scanner.ui.theme.PaperleafTheme

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(withAppLanguage(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as PaperleafApp
        setContent {
            val dark = isDark(app.theme.choice, isSystemInDarkTheme())
            // Bar icons follow the chosen theme, not the phone's.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
                onDispose { }
            }
            PaperleafTheme(dark) { AppNav() }
        }
    }
}
