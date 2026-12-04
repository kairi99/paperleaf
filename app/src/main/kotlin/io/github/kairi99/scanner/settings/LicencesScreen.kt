// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The bundled NOTICE text (res/raw/notice.txt, a copy of /NOTICE), read off the main thread, in a scrolling selectable block. */
@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    var loading by remember { mutableStateOf(true) }
    val text by produceState("") {
        value = withContext(Dispatchers.IO) { resources.openRawResource(R.raw.notice).bufferedReader().use { it.readText() } }
        loading = false
    }
    Column(Modifier.fillMaxSize().background(Clear.colors.background).safeDrawingPadding()) {
        Header(stringResource(R.string.settings_licences), onBack)
        if (loading) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { LoadingRing(announce = true) }
        else SelectionContainer(Modifier.weight(1f)) {
            ClearText(remember(text) { joinParagraphs(text) }, Modifier.verticalScroll(rememberScrollState()).padding(ClearSpacing.l), style = Clear.type.footnote)
        }
    }
}

private val KEY_LINE = Regex("^[A-Za-z][A-Za-z0-9 ()./_-]*:\\s+\\S")

/**
 * Display text for NOTICE: leading indentation is dropped; blank lines stay paragraph breaks; "-", "*", "|" lines and
 * "Key: value" lines start a new line; any other line joins the line before it when that line is text or a key line and
 * this one is indented at least as far (a hard-wrapped paragraph, or a deeper continuation of a value).
 */
internal fun joinParagraphs(text: String): String {
    val out = StringBuilder()
    var prevJoinable = false
    var prevIndent = 0
    for (raw in text.lines()) {
        val line = raw.trim()
        val indent = raw.length - raw.trimStart().length
        val special = line.isNotEmpty() && line.first() in "-*|"
        val key = !special && KEY_LINE.containsMatchIn(line)
        val joins = line.isNotEmpty() && !special && !key && prevJoinable && indent >= prevIndent
        if (out.isNotEmpty()) out.append(if (joins) " " else "\n")
        out.append(line)
        prevJoinable = line.isNotEmpty() && !special
        prevIndent = indent
    }
    return out.toString()
}
