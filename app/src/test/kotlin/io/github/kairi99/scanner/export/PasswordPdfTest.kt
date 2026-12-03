// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.text.PDFTextStripper
import org.assertj.core.api.Assertions.assertThat
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.UUID
import javax.imageio.ImageIO

/**
 * Password PDFs. The PDF checks run on DESKTOP PdfBox 2.0.27 (the same StandardSecurityHandler code as PdfBox-Android) with
 * Bouncy Castle absent from the test classpath, which is what the app ships: AES-256 needs javax.crypto only.
 */
class PasswordPdfTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pw = "tr0ub4dor".toCharArray()
    private val words = PageText(listOf(OcrWord("alquiler", listOf(0.1, 0.1, 0.5, 0.15))), "alquiler")

    private fun jpeg(): PdfJpeg {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB), "jpg", out)
        return PdfJpeg(out.toByteArray(), 600, 800)
    }

    private fun protectedPdf(): ByteArray {
        val out = ByteArrayOutputStream()
        val pages = listOf(PdfPageInput(null, { jpeg() }, { words }))
        runBlocking { PdfWriter(true) { PdfWriterTest.DesktopSink() }.write(pages, out, {}, false, pw) }
        return out.toByteArray()
    }

    @Test fun bouncyCastleIsNotOnTheClasspath() {
        assertThrows(ClassNotFoundException::class.java) { Class.forName("org.bouncycastle.jce.provider.BouncyCastleProvider") }
    }

    @Test fun protectedPdfNeedsPassword() {
        val bytes = protectedPdf()
        assertThrows(InvalidPasswordException::class.java) { PDDocument.load(bytes).close() }
        assertThrows(InvalidPasswordException::class.java) { PDDocument.load(bytes, "wrong-one").close() }
        PDDocument.load(bytes, String(pw)).use {
            assertThat(it.isEncrypted).isTrue()
            assertThat(it.encryption.length).isEqualTo(256) // AES-256
            assertThat(it.currentAccessPermission.canPrint()).isTrue()
            assertThat(it.currentAccessPermission.canExtractContent()).isTrue()
        }
    }

    @Test fun protectedSearchablePdfKeepsText() {
        PDDocument.load(protectedPdf(), String(pw)).use { assertThat(PDFTextStripper().getText(it)).contains("alquiler") }
    }

    @Test fun qpdfAlsoSaysItNeedsAPassword() {
        val qpdf = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "qpdf") }.firstOrNull { it.canExecute() }
        assumeTrue("qpdf is not installed", qpdf != null)
        val f = tmp.newFile("p.pdf").also { it.writeBytes(protectedPdf()) }
        val p = ProcessBuilder(qpdf!!.path, "--requires-password", f.path).start()
        assertThat(p.waitFor()).isEqualTo(1) // 1 = encrypted, a password is needed
        val q = ProcessBuilder(qpdf.path, "--requires-password", "--password=" + String(pw), f.path).start()
        assertThat(q.waitFor()).isEqualTo(3) // 3 = encrypted but the given password works
    }

    // ---- the Export sheet's state ----

    private class Sink : PdfSink {
        var lockedWith: String? = null
        override fun textWidth(text: String) = 500f * text.length
        override fun addPage(widthPt: Float, heightPt: Float, jpeg: ByteArray, runs: List<TextRun>) {}
        override fun protect(userPassword: CharArray) { lockedWith = String(userPassword) }
        override fun save(out: OutputStream) { out.write(1) }
        override fun close() {}
    }

    private class Source : ExportSource {
        override suspend fun image(page: StoredPage, watermark: WatermarkSpec?) = PdfJpeg(ByteArray(1), 1, 1)
        override fun pdfPage(page: StoredPage, watermark: WatermarkSpec?) = PdfPageInput(null, { PdfJpeg(ByteArray(1), 1, 1) }, { PageText(emptyList(), "") })
        override suspend fun wordPage(page: StoredPage) = error("no word")
        override fun watermarkPng(spec: WatermarkSpec) = error("no watermark")
    }

    private class Docs : Documents {
        override fun open(uri: String): OutputStream = ByteArrayOutputStream()
        override fun delete(uri: String) = true
        override fun listNames(tree: String) = emptySet<String>()
        override fun create(tree: String, name: String, mime: String) = "$tree/$name"
    }

    private val sinks = mutableListOf<Sink>()
    private fun vm(): ExportViewModel {
        val runner = ExportRunner(Source(), { File(tmp.root, UUID.randomUUID().toString()).also { it.mkdirs() } }, { Sink().also { sinks += it } }, Docs(), Dispatchers.Unconfined)
        val doc = StoredDocument(id = "d", name = "Lease", createdAt = 0, pages = listOf(StoredPage("p1", "photo-1.jpg", null)))
        return ExportViewModel(runner, { doc }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)).also { it.load(); it.searchable = false }
    }

    @Test fun mismatchedPasswordsBlockExport() {
        val vm = vm()
        assertThat(vm.setPassword("abcd".toCharArray(), "abce".toCharArray())).isFalse()
        assertThat(vm.setPassword("abc".toCharArray(), "abc".toCharArray())).isFalse() // under 4 characters
        assertThat(vm.password).isNull()
        vm.onPicked("file")
        assertThat(sinks.single().lockedWith).isNull() // nothing was locked, so the screen never offers the "protected" message for it
        assertThat(vm.saved!!.passwordProtected).isFalse()
        assertThat(vm.setPassword("abcd".toCharArray(), "abcd".toCharArray())).isTrue()
    }

    @Test fun passwordOffForEachNewExport() {
        val vm = vm()
        vm.setPassword(pw, pw)
        val mine = vm.password!!
        vm.onPicked("file")
        assertThat(sinks.single().lockedWith).isEqualTo(String(pw))
        assertThat(vm.saved!!.passwordProtected).isTrue()
        assertThat(vm.password).isNull() // cleared once the export finished
        assertThat(mine.all { it == '\u0000' }).isTrue() // and the array itself was wiped
        vm.setPassword(pw, pw)
        vm.reset()
        assertThat(vm.password).isNull()
        vm.setPassword(pw, pw)
        vm.formats = setOf(ExportFormat.IMAGE) // the password is for the PDF only
        vm.onPicked("file")
        assertThat(vm.saved!!.passwordProtected).isFalse()
    }

    @Test fun passwordNeverWrittenToPrefsOrLogs() {
        val main = File("src/main/kotlin")
        assertThat(main.isDirectory).isTrue()
        val bad = Regex("""Log\.|println|Timber|putString|putStringSet|SavedStateHandle|rememberSaveable|Exception\(|error\(""")
        val hits = main.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (line.contains("assword", true) && bad.containsMatchIn(line)) "${f.name}:${i + 1}: $line" else null }
        }.toList()
        assertThat(hits).isEmpty()
        // the sheet keeps the typed text in plain remember state only
        assertThat(File(main, "io/github/kairi99/scanner/export/PasswordSheet.kt").readText()).doesNotContain("rememberSaveable")
        // and the password is not in the Export sheet's saved-state variables
        val sheet = File(main, "io/github/kairi99/scanner/export/ExportSheet.kt").readLines().filter { it.contains("rememberSaveable") }
        assertThat(sheet.none { it.contains("assword") }).isTrue()
    }
}
