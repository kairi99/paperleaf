// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.locale

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

private val supported = setOf("en", "es")

private fun supportedLanguage(tag: String?): String? =
    tag?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT)?.takeIf { it in supported }

/**
 * The language the app shows: the language the person chose for this app (Android 13+) if we support it, else the
 * phone's FIRST language (any region), else English. Android's own matching would look further down the list.
 */
fun chooseAppLanguage(firstSystemLanguageTag: String, appSetting: String?): String =
    supportedLanguage(appSetting) ?: supportedLanguage(firstSystemLanguageTag) ?: "en"

/** Wraps [base] so its resources use [chooseAppLanguage]. Call from Activity.attachBaseContext, on every Android version. */
// We ship APKs, not Play app bundles, so no language splits can strip the resources this context asks for.
@SuppressLint("AppBundleLocaleChanges")
fun withAppLanguage(base: Context): Context {
    val system = Resources.getSystem().configuration.locales
    val first = if (system.isEmpty) "" else system[0].toLanguageTag()
    val setting = if (Build.VERSION.SDK_INT >= 33) {
        base.getSystemService(LocaleManager::class.java)?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag()
    } else null
    val config = Configuration(base.resources.configuration)
    config.setLocales(LocaleList(Locale.forLanguageTag(chooseAppLanguage(first, setting))))
    return base.createConfigurationContext(config)
}
