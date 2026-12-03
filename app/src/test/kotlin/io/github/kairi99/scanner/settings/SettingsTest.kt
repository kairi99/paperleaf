// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.settings

import io.github.kairi99.scanner.camera.AUTO_CAPTURE_KEY
import io.github.kairi99.scanner.nav.Routes
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

/** Runs in the app module folder, like the other tests that read repo files. */
class SettingsTest {
    private class FakeStore(val map: MutableMap<String, String> = mutableMapOf()) : ThemeStore {
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
    }

    @Test fun themeChoiceOverridesSystem() {
        assertThat(isDark(ThemeChoice.LIGHT, systemDark = true)).isFalse()
        assertThat(isDark(ThemeChoice.DARK, systemDark = false)).isTrue()
        assertThat(isDark(ThemeChoice.SYSTEM, systemDark = true)).isTrue()
        assertThat(isDark(ThemeChoice.SYSTEM, systemDark = false)).isFalse()
    }

    @Test fun themeDefaultIsSystem() {
        assertThat(ThemeSetting(FakeStore()).choice).isEqualTo(ThemeChoice.SYSTEM)
    }

    @Test fun unknownThemeValueIsSystem() {
        for (bad in listOf("", "dark", "BLUE", " DARK")) {
            assertThat(ThemeSetting(FakeStore(mutableMapOf("theme" to bad))).choice).describedAs(bad).isEqualTo(ThemeChoice.SYSTEM)
        }
    }

    @Test fun themeChoiceRoundTrip() {
        val store = FakeStore()
        val setting = ThemeSetting(store)
        for (c in ThemeChoice.entries) {
            setting.choice = c
            assertThat(store.map["theme"]).isEqualTo(c.name)
            assertThat(ThemeSetting(store).choice).isEqualTo(c)
        }
    }

    @Test fun settingsAndCameraShareAutoCaptureKey() {
        assertThat(AUTO_CAPTURE_KEY).isEqualTo("auto_capture")
        // The app has one autoCaptureSetting object, and both screens take it; this guards the key itself and the app wiring.
        val app = File("src/main/kotlin/io/github/kairi99/scanner/PaperleafApp.kt").readText()
        assertThat(app).contains("putBoolean(AUTO_CAPTURE_KEY")
        assertThat(File("src/main/kotlin/io/github/kairi99/scanner/nav/AppNav.kt").readText()).contains("app.autoCaptureSetting")
    }

    @Test fun settingsRoutes() {
        assertThat(Routes.SETTINGS).isEqualTo("settings")
        assertThat(Routes.LICENCES).isEqualTo("licences")
    }

    @Test fun noticeResourceMatchesRepoNotice() {
        val bundled = File("src/main/res/raw/notice.txt").readBytes()
        assertThat(bundled).isNotEmpty()
        assertThat(bundled).isEqualTo(File("../NOTICE").readBytes())
    }

    @Test fun backupRulesExcludeEverything() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/data_extraction_rules.xml"))
        val domains = setOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val s = doc.getElementsByTagName(section)
            assertThat(s.length).describedAs(section).isEqualTo(1)
            val kids = s.item(0).childNodes
            val rules = (0 until kids.length).map { kids.item(it) }.filter { it.nodeType == org.w3c.dom.Node.ELEMENT_NODE }
            assertThat(rules.map { it.nodeName }.toSet()).describedAs(section).containsExactly("exclude")
            assertThat(rules.map { it.attributes.getNamedItem("domain").nodeValue }.toSet()).describedAs(section).isEqualTo(domains)
            assertThat(rules.map { it.attributes.getNamedItem("path").nodeValue }.toSet()).describedAs(section).containsExactly(".")
        }
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertThat(manifest).contains("android:allowBackup=\"false\"").contains("android:dataExtractionRules=\"@xml/data_extraction_rules\"")
            .contains("android:fullBackupContent=\"false\"")
    }
}
