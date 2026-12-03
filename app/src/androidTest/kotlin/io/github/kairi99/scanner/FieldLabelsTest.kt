// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kairi99.scanner.export.PasswordSheet
import io.github.kairi99.scanner.home.SearchField
import io.github.kairi99.scanner.ui.theme.PaperleafTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** TalkBack reads the AccessibilityNodeInfo, so the labels are checked there, not only in the semantics tree. */
class FieldLabelsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val res = InstrumentationRegistry.getInstrumentation().targetContext.resources

    private fun fieldInfos(): List<android.view.accessibility.AccessibilityNodeInfo> {
        val ids = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { it.id }
        val host = generateSequence(listOf(rule.activity.window.decorView)) { l -> l.filterIsInstance<ViewGroup>().flatMap { g -> (0 until g.childCount).map { g.getChildAt(it) } } }
            .takeWhile { it.isNotEmpty() }.flatten().first { it.javaClass.simpleName == "AndroidComposeView" }
        var out = emptyList<android.view.accessibility.AccessibilityNodeInfo>()
        rule.runOnUiThread { out = ids.map { host.accessibilityNodeProvider.createAccessibilityNodeInfo(it)!! } }
        return out
    }

    @Test fun passwordFieldsAreLabelledAndMasked() {
        rule.setContent { PaperleafTheme { PasswordSheet(false, { _, _ -> }, {}, {}) } }
        val labels = listOf(res.getString(R.string.pw_field), res.getString(R.string.pw_confirm))
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("abcd")
        rule.waitForIdle()
        val infos = fieldInfos()
        labels.forEachIndexed { i, l -> assertTrue("label '$l' on field $i, was '${infos[i].contentDescription}'", infos[i].contentDescription?.contains(l) == true) }
        infos.forEach { assertFalse("password leaked: ${it.text}", it.text?.contains("abcd") == true) }
    }

    @Test fun searchFieldIsLabelled() {
        rule.setContent { PaperleafTheme { SearchField("", {}) } }
        val l = res.getString(R.string.home_search_hint)
        val info = fieldInfos().single()
        assertTrue("was '${info.contentDescription}'", info.contentDescription?.contains(l) == true)
    }
}
