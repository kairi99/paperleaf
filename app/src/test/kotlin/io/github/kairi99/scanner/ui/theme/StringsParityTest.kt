// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.theme

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

/** Every English string has a Spanish one with the same placeholders (the test runs in the app module folder). */
class StringsParityTest {
    private fun load(path: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))
        val out = mutableMapOf<String, String>()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) out[strings.item(i).attributes.getNamedItem("name").nodeValue] = strings.item(i).textContent
        val items = doc.getElementsByTagName("item") // plurals: key is name#quantity
        for (i in 0 until items.length) {
            val n = items.item(i)
            out[n.parentNode.attributes.getNamedItem("name").nodeValue + "#" + n.attributes.getNamedItem("quantity").nodeValue] = n.textContent
        }
        return out
    }

    private val en = load("src/main/res/values/strings.xml")
    private val es = load("src/main/res/values-es/strings.xml")
    private val placeholder = Regex("%(\\d+\\$)?[sd]")

    /** Plural quantities differ by language (Spanish has "many"), so plurals are compared by name, not by quantity. */
    private fun names(m: Map<String, String>) = m.keys.map { it.substringBefore('#') }.toSet()

    @Test fun sameKeys() {
        assertThat(en).isNotEmpty()
        assertThat(names(es)).isEqualTo(names(en))
        assertThat(es.keys.filter { '#' !in it }.toSet()).isEqualTo(en.keys.filter { '#' !in it }.toSet())
    }

    @Test fun samePlaceholdersAndNothingEmpty() {
        for ((k, v) in en.filterKeys { '#' !in it }) {
            assertThat(v.trim()).describedAs(k).isNotEmpty()
            assertThat(es.getValue(k).trim()).describedAs("es $k").isNotEmpty()
            assertThat(placeholder.findAll(es.getValue(k)).map { it.value }.sorted().toList())
                .describedAs("placeholders of $k").isEqualTo(placeholder.findAll(v).map { it.value }.sorted().toList())
        }
        for ((k, v) in es) assertThat(v.trim()).describedAs("es $k").isNotEmpty()
    }

    /** Words and format names that are the same in both languages. Keep this list tiny. */
    private val sameInBoth = setOf("camera_capture_manual", "camera_zoom", "filter_eco", "export_format_pdf", "export_format_word")

    @Test fun allStringsTranslated() {
        val untranslated = en.filter { (k, v) -> '#' !in k && k !in sameInBoth && es[k] == v }.keys
        assertThat(untranslated).describedAs("same as English").isEmpty()
        val enPlurals = en.filterKeys { '#' in it }
        for (name in names(enPlurals)) {
            val spanish = es.filterKeys { it.substringBefore('#') == name }
            assertThat(spanish).describedAs("plural $name").isNotEmpty()
            assertThat(enPlurals.filterKeys { it.substringBefore('#') == name }.values.toSet().intersect(spanish.values.toSet())).describedAs("plural $name same as English").isEmpty()
        }
        assertThat(es.values.filter { it.contains("  ") }).describedAs("double spaces").isEmpty()
    }
}
