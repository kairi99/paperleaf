// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** SharedPreferences key of the theme choice, stored as the enum's name. */
const val THEME_KEY = "theme"

fun isDark(choice: ThemeChoice, systemDark: Boolean) = when (choice) {
    ThemeChoice.SYSTEM -> systemDark
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
}

/** The little slice of SharedPreferences the theme needs, so tests can fake it. */
interface ThemeStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

/** The theme choice as an observable holder: screens read [choice] in composition and change at once when it is set. */
class ThemeSetting(private val store: ThemeStore) {
    // A missing or unknown value is SYSTEM.
    private var current by mutableStateOf(ThemeChoice.entries.firstOrNull { it.name == store.getString(THEME_KEY) } ?: ThemeChoice.SYSTEM)

    var choice: ThemeChoice
        get() = current
        set(value) { current = value; store.putString(THEME_KEY, value.name) }
}
