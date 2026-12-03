// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ocr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kairi99.scanner.settings.ThemeStore

/** SharedPreferences key of the text recognition languages. */
const val OCR_LANGS_KEY = "ocr_langs"

/** The languages Tesseract is told to read, as its "+" joined codes. Only these three values exist. */
object OcrLanguages {
    const val BOTH = "eng+spa"
    private val ALLOWED = setOf("eng", "spa", BOTH)

    /** Any missing or unknown stored value is both languages. */
    fun normalise(value: String?): String = if (value in ALLOWED) value!! else BOTH

    fun canUncheck(current: String) = current == BOTH

    /** Flips [lang] ("eng" or "spa"); the last checked language stays on. */
    fun toggle(current: String, lang: String): String {
        require(lang == "eng" || lang == "spa") { "unknown language $lang" }
        val c = normalise(current)
        return when {
            c == BOTH -> if (lang == "eng") "spa" else "eng"
            c == lang -> c
            else -> BOTH
        }
    }
}

/** The language choice as an observable holder (like the theme): the Settings row and Copy text's sheet change together. */
class OcrLanguageSetting(private val store: ThemeStore) {
    private var current by mutableStateOf(OcrLanguages.normalise(store.getString(OCR_LANGS_KEY)))

    val value: String get() = current

    fun toggle(lang: String) {
        current = OcrLanguages.toggle(current, lang)
        store.putString(OCR_LANGS_KEY, current)
    }
}
