// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.signature.Ink
import io.github.kairi99.scanner.signature.SignatureStroke
import io.github.kairi99.scanner.signature.StoredSignature
import io.github.kairi99.scanner.signature.signatureGeometry
import io.github.kairi99.scanner.word.DocxBlock
import io.github.kairi99.scanner.word.DocxAlign
import io.github.kairi99.scanner.word.DocxPage
import io.github.kairi99.scanner.word.DocxSignature
import io.github.kairi99.scanner.word.DocxStyle
import io.github.kairi99.scanner.word.DocxWriter
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.assertj.core.api.Assertions.assertThat
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/** PC checks: a signed, password-protected searchable PDF, and a Word file with a signature, opened in LibreOffice when it is installed. */
class SignedPdfChecksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pw = "tr0ub4dor".toCharArray()
    private val box = listOf(0.5, 0.7, 0.9, 0.8)
    private val sig = StoredSignature("s1", 3, Ink.BLACK, 3.0, listOf(SignatureStroke(listOf(0.0, 0.5, 0.3, 0.1, 0.6, 0.9, 1.0, 0.5))))

    /** Draws the signature on a white page with the app's own geometry (signatureGeometry); only the Android Path smoothing is replaced by straight segments. */
    private fun signedPageJpeg(): PdfJpeg {
        val w = 600; val h = 800
        val im = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        im.createGraphics().apply {
            color = Color.WHITE; fillRect(0, 0, w, h)
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val g = signatureGeometry(box, sig, w, h)
            color = Color(g.argb); stroke = BasicStroke(g.widthPx, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            for (s in g.strokes) draw(Path2D.Float().apply {
                moveTo(s.points[0], s.points[1]); for (i in 1 until s.points.size / 2) lineTo(s.points[2 * i], s.points[2 * i + 1])
            })
            dispose()
        }
        return PdfJpeg(ByteArrayOutputStream().also { ImageIO.write(im, "jpg", it) }.toByteArray(), w, h)
    }

    private fun protectedPdf(): ByteArray {
        val out = ByteArrayOutputStream()
        val words = PageText(listOf(OcrWord("alquiler", listOf(0.1, 0.1, 0.5, 0.15))), "alquiler")
        runBlocking { PdfWriter(true) { PdfWriterTest.DesktopSink() }.write(listOf(PdfPageInput(null, { signedPageJpeg() }, { words })), out, {}, false, pw) }
        return out.toByteArray()
    }

    private fun darkIn(im: BufferedImage, b: List<Double>, margin: Int = 6): Int {
        var n = 0
        for (y in (b[1] * im.height).toInt() - margin..(b[3] * im.height).toInt() + margin)
            for (x in (b[0] * im.width).toInt() - margin..(b[2] * im.width).toInt() + margin) {
                if (x !in 0 until im.width || y !in 0 until im.height) continue
                val c = Color(im.getRGB(x, y)); if (c.red + c.green + c.blue < 240) n++
            }
        return n
    }

    private fun soffice() = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "soffice") }.firstOrNull { it.canExecute() }

    /** Converts [src] with soffice in a private profile; returns soffice's output text. */
    private fun convert(soffice: File, src: File, outDir: File, filter: String): String {
        val proc = ProcessBuilder(soffice.path, "--headless", "--norestore", "-env:UserInstallation=file://${outDir.path}/lo-profile",
            "--convert-to", filter, "--outdir", outDir.path, src.path).redirectErrorStream(true).start()
        try {
            val out = proc.inputStream.bufferedReader().readText()
            assertThat(proc.waitFor(90, TimeUnit.SECONDS)).isTrue()
            return out
        } finally { proc.destroyForcibly().waitFor() }
    }

    @Test fun signedProtectedSearchablePdfOpensWithPassword() {
        val bytes = protectedPdf()
        assertThrows(InvalidPasswordException::class.java) { PDDocument.load(bytes).close() }
        PDDocument.load(bytes, String(pw)).use {
            assertThat(it.numberOfPages).isEqualTo(1)
            assertThat(it.isEncrypted).isTrue()
            assertThat(it.encryption.length).isEqualTo(256) // AES-256
            assertThat(it.encryption.stdCryptFilterDictionary.cryptFilterMethod.name).isEqualTo("AESV3")
            assertThat(PDFTextStripper().getText(it)).contains("alquiler")
            assertThat(darkIn(PDFRenderer(it).renderImageWithDPI(0, 72f), box)).isGreaterThan(50) // the signature is on the page
        }
    }

    @Test fun libreOfficeDoesNotOpenProtectedPdfWithoutPassword() {
        val so = soffice(); assumeTrue("soffice not on PATH", so != null)
        val dir = tmp.newFolder(); val f = File(dir, "p.pdf").also { it.writeBytes(protectedPdf()) }
        val log = convert(so!!, f, dir, "png")
        // shortcut: the headless converter cannot take a password, so the only check is that it yields no readable page
        assertThat(File(dir, "p.png").exists()).`as`("soffice said: $log").isFalse()
    }

    @Test fun wordSignatureVisibleInLibreOffice() {
        val so = soffice(); assumeTrue("soffice not on PATH", so != null)
        val dir = tmp.newFolder()
        val png = ByteArrayOutputStream().also {
            val im = BufferedImage(120, 40, BufferedImage.TYPE_INT_ARGB)
            im.createGraphics().apply { color = Color.BLACK; fillRect(10, 15, 100, 10); dispose() }
            ImageIO.write(im, "png", it)
        }.toByteArray()
        val sbox = listOf(0.5, 0.6, 0.8, 0.7)
        val docx = File(dir, "signed.docx")
        docx.outputStream().use {
            DocxWriter().write(it, listOf(DocxPage(210.0, 297.0, listOf(DocxBlock.Paragraph("Contrato de alquiler", DocxStyle.NORMAL, 11, DocxAlign.LEFT)), listOf(DocxSignature(png, sbox)))), null)
        }
        val log = convert(so!!, docx, dir, "pdf")
        val pdf = File(dir, "signed.pdf")
        assertThat(pdf.exists()).`as`("soffice said: $log").isTrue()
        PDDocument.load(pdf).use {
            assertThat(PDFTextStripper().getText(it)).contains("alquiler")
            val im = PDFRenderer(it).renderImageWithDPI(0, 72f)
            assertThat(darkIn(im, sbox, 10)).`as`("dark pixels in the signature box").isGreaterThan(300)
            assertThat(darkIn(im, sbox, 0)).isGreaterThan(300) // inside the box itself, not only its margin
        }
    }
}
