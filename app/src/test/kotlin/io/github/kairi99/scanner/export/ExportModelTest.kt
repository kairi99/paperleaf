// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExportModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun name(n: String) = safeFileName(n, "pdf", "Scan")

    @Test fun fileNameIsSafe() {
        assertThat(name("../../etc")).doesNotContain("/").doesNotContain("\\")
        assertThat(name(".hidden")).isEqualTo("hidden.pdf")
        assertThat(name("a/b:c")).isEqualTo("a-b-c.pdf")
        assertThat(name("Recibo nº 5 ¿ok?")).isEqualTo("Recibo nº 5 ¿ok-.pdf")
        assertThat(name("á".repeat(200))).isEqualTo("á".repeat(80) + ".pdf")
        assertThat(name("😀📄")).isEqualTo("Scan.pdf")
        assertThat(name("   ")).isEqualTo("Scan.pdf")
        assertThat(name("Hi 😀 there")).isEqualTo("Hi there.pdf")
        // surrogate pair (a letter outside the BMP) at the cut is not split
        val cut = name("a".repeat(79) + "𝐀")
        assertThat(cut).isEqualTo("a".repeat(79) + ".pdf")
    }

    @Test fun imageNamesAreNumberedAndUnique() {
        assertThat(numberedImageNames("Recibo", 1) { false }).containsExactly("Recibo.jpg")
        assertThat(numberedImageNames("Recibo", 2) { false }).containsExactly("Recibo 1.jpg", "Recibo 2.jpg")
        val taken = setOf("Recibo 1.jpg", "Recibo 1 (2).jpg")
        assertThat(numberedImageNames("Recibo", 2) { it in taken }).containsExactly("Recibo 1 (3).jpg", "Recibo 2.jpg")
    }

    private fun session(files: ExportFiles, modified: Long) = files.newSession().also { it.setLastModified(modified) }

    @Test fun oldExportFoldersAreCleaned() {
        val now = 10L * 24 * 3600 * 1000
        val files = ExportFiles(tmp.root) { now }
        val h = 3600L * 1000
        val old = session(files, now - 50 * h).also { File(it, "a.pdf").writeText("x"); it.setLastModified(now - 50 * h) }
        val newest = session(files, now - 25 * h) // older than 24 h but the newest session: kept
        val other = File(tmp.root, "other").also { it.mkdirs(); it.setLastModified(0) }
        files.cleanOld()
        assertThat(old).doesNotExist()
        assertThat(newest).exists()
        assertThat(other).exists()
    }

    @Test fun recentExportFoldersKept() {
        val now = 10L * 24 * 3600 * 1000
        val files = ExportFiles(tmp.root) { now }
        val a = session(files, now - 23L * 3600 * 1000)
        val b = session(files, now - 1000)
        files.cleanOld()
        assertThat(a).exists()
        assertThat(b).exists()
    }
}
