// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.imaging.render.PaperSize
import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.assertj.core.api.Assertions.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import javax.imageio.ImageIO

/**
 * These run on the PC against DESKTOP PdfBox 2.0.27 (tests only): PdfBox-Android needs Android classes and can't run on the JVM.
 * The writer's own logic (page sizes, text placement, WinAnsi, OCR-failure handling, cancel) is the real code. [DesktopSink] is
 * a copy of PdfBoxSink's drawing calls on the desktop package names, so PdfBoxSink itself is NOT run here.
 */
class PdfWriterTest {
    internal class DesktopSink : PdfSink {
        val doc = PDDocument(org.apache.pdfbox.io.MemoryUsageSetting.setupTempFileOnly())
        var closed = false
        private val font = PDType1Font.HELVETICA
        override fun textWidth(text: String) = font.getStringWidth(text)
        override fun addPage(widthPt: Float, heightPt: Float, jpeg: ByteArray, runs: List<TextRun>) {
            val page = PDPage(PDRectangle(widthPt, heightPt))
            doc.addPage(page)
            val image = JPEGFactory.createFromByteArray(doc, jpeg)
            PDPageContentStream(doc, page).use { cs ->
                cs.drawImage(image, 0f, 0f, widthPt, heightPt)
                for (r in runs) {
                    cs.beginText(); cs.setRenderingMode(RenderingMode.NEITHER); cs.setFont(font, r.fontSize)
                    cs.setHorizontalScaling(r.hScale); cs.newLineAtOffset(r.x, r.y); cs.showText(r.text); cs.endText()
                }
            }
        }
        override fun protect(userPassword: CharArray) {
            val policy = org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner-" + userPassword.size, String(userPassword), org.apache.pdfbox.pdmodel.encryption.AccessPermission())
            policy.encryptionKeyLength = 256
            doc.protect(policy)
        }
        override fun save(out: OutputStream) = doc.save(out)
        override fun close() { closed = true; doc.close() }
    }

    private fun jpeg(w: Int, h: Int): PdfJpeg {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "jpg", out)
        return PdfJpeg(out.toByteArray(), w, h)
    }

    private fun input(text: PageText?, w: Int = 600, h: Int = 800, hint: PaperSize? = null) =
        PdfPageInput(hint, { jpeg(w, h) }, { text ?: throw IllegalStateException("ocr failed") })

    private fun write(pages: List<PdfPageInput>, searchable: Boolean = true, allowMissing: Boolean = false): Triple<PdfResult, ByteArray, DesktopSink?> {
        var sink: DesktopSink? = null
        val out = ByteArrayOutputStream()
        val r = runBlocking { PdfWriter(searchable) { DesktopSink().also { sink = it } }.write(pages, out, {}, allowMissing) }
        return Triple(r, out.toByteArray(), sink)
    }

    private val words1 = PageText(listOf(OcrWord("año", listOf(0.1, 0.1, 0.3, 0.14)), OcrWord("¿Dónde?", listOf(0.1, 0.3, 0.5, 0.35))), "año ¿Dónde?")
    private val words2 = PageText(listOf(OcrWord("pingüino", listOf(0.2, 0.5, 0.6, 0.56))), "pingüino")

    @Test fun pdfHasOnePagePerScanPage() {
        val (r, bytes, sink) = write(listOf(input(words1), input(words2), input(null.let { PageText(emptyList(), "") })))
        assertThat(r).isEqualTo(PdfResult.Written(3))
        PDDocument.load(bytes).use { assertThat(it.numberOfPages).isEqualTo(3) }
        assertThat(sink!!.closed).isTrue()
    }

    @Test fun paperSizeChosenByAspect() {
        fun mm(p: Pair<Float, Float>) = (p.first * 25.4f / 72f).toDouble() to (p.second * 25.4f / 72f).toDouble()
        fun near(p: Pair<Double, Double>, w: Double, h: Double) = assertThat(p.first).isCloseTo(w, org.assertj.core.data.Offset.offset(0.1)).also {
            assertThat(p.second).isCloseTo(h, org.assertj.core.data.Offset.offset(0.1))
        }
        near(mm(pageSizeFor(2100, 2970, null)), 210.0, 297.0) // A4
        near(mm(pageSizeFor(2970, 2100, null)), 297.0, 210.0) // A4 landscape
        near(mm(pageSizeFor(2159, 2794, null)), 215.9, 279.4) // Letter
        near(mm(pageSizeFor(2794, 2159, null)), 279.4, 215.9)
        near(mm(pageSizeFor(2100, 3000, null)), 210.0, 297.0) // within 3% of A4
        near(mm(pageSizeFor(1000, 2000, null)), 210.0, 420.0) // receipt: 210 mm wide
        near(mm(pageSizeFor(2000, 1000, null)), 210.0, 105.0) // landscape stays landscape
        near(mm(pageSizeFor(900, 600, PaperSize.LETTER)), 215.9, 279.4) // hint wins
        val tooFar = mm(pageSizeFor(1000, (1000 * 297 / 210.0 * 1.05).toInt(), null)) // 5% off A4 and Letter
        assertThat(tooFar.first).isCloseTo(210.0, org.assertj.core.data.Offset.offset(0.1))
        assertThat(tooFar.second).isNotCloseTo(297.0, org.assertj.core.data.Offset.offset(1.0))
    }

    @Test fun invisibleTextIsExtractable() {
        val (_, bytes, _) = write(listOf(input(words1), input(words2)))
        PDDocument.load(bytes).use { d ->
            val s = PDFTextStripper()
            s.startPage = 1; s.endPage = 1
            val p1 = s.getText(d)
            assertThat(p1).contains("año").contains("¿Dónde?")
            s.startPage = 2; s.endPage = 2
            assertThat(s.getText(d)).contains("pingüino")
        }
        assertThat(winAnsiSafe("año 漢 😀 ü")).isEqualTo("año ? ? ü")
    }

    @Test fun textLinesUpWithBox() {
        val (_, bytes, _) = write(listOf(input(words1)))
        PDDocument.load(bytes).use { d ->
            val w = d.getPage(0).mediaBox.width.toDouble(); val h = d.getPage(0).mediaBox.height.toDouble()
            val found = mutableListOf<TextPosition>()
            object : PDFTextStripper() {
                override fun writeString(text: String, positions: MutableList<TextPosition>) { found += positions }
            }.getText(d)
            assertThat(found).isNotEmpty
            val tol = org.assertj.core.data.Offset.offset(0.02)
            for (word in words1.words) {
                val at = found.indexOfFirst { it.unicode == word.text.substring(0, 1) && Math.abs(it.xDirAdj / w - word.box[0]) < 0.05 }
                assertThat(at).isGreaterThanOrEqualTo(0)
                val first = found[at]; val last = found[at + word.text.length - 1]
                assertThat(last.unicode).isEqualTo(word.text.last().toString())
                assertThat(first.xDirAdj.toDouble() / w).isCloseTo(word.box[0], tol)
                assertThat(first.yDirAdj.toDouble() / h).isCloseTo(word.box[3], tol) // baseline on the box bottom
                assertThat((last.xDirAdj + last.widthDirAdj).toDouble() / w).isCloseTo(word.box[2], tol) // right edge
            }
        }
    }

    @Test fun ocrFailureOffersPlainPdf() {
        val pages = listOf(input(words1), input(null), input(words2))
        val (r, bytes, sink) = write(pages)
        assertThat(r).isEqualTo(PdfResult.OcrMissing(listOf(2)))
        assertThat(bytes).isEmpty() // nothing written, no document started
        assertThat(sink).isNull()
        val (r2, bytes2, _) = write(pages, allowMissing = true)
        assertThat(r2).isEqualTo(PdfResult.Written(3))
        PDDocument.load(bytes2).use { d ->
            assertThat(d.numberOfPages).isEqualTo(3)
            val s = PDFTextStripper(); s.startPage = 2; s.endPage = 2
            assertThat(s.getText(d).trim()).isEmpty()
        }
        // searchable off: no OCR at all, so a failing OCR doesn't matter
        assertThat(write(pages, searchable = false).first).isEqualTo(PdfResult.Written(3))
    }

    @Test fun cancelBetweenPagesClosesDocument() {
        var sink: DesktopSink? = null
        val pages = listOf(
            PdfPageInput(null, { jpeg(600, 800) }, { PageText(emptyList(), "") }),
            PdfPageInput(null, { throw CancellationException("stop") }, { PageText(emptyList(), "") }),
        )
        assertThrows(CancellationException::class.java) {
            runBlocking { PdfWriter { DesktopSink().also { sink = it } }.write(pages, ByteArrayOutputStream(), {}) }
        }
        assertThat(sink!!.closed).isTrue()
    }

    @Test fun allThreeFormatsInOneSession() {
        val root = java.nio.file.Files.createTempDirectory("export-all").toFile()
        val source = object : ExportSource {
            override suspend fun image(page: io.github.kairi99.scanner.storage.StoredPage, watermark: WatermarkSpec?) = jpeg(60, 80)
            override fun pdfPage(page: io.github.kairi99.scanner.storage.StoredPage, watermark: WatermarkSpec?) = input(PageText(emptyList(), ""))
            override suspend fun wordPage(page: io.github.kairi99.scanner.storage.StoredPage) =
                io.github.kairi99.scanner.word.DocxPage(210.0, 297.0, listOf(io.github.kairi99.scanner.word.DocxBlock.Paragraph("hola", io.github.kairi99.scanner.word.DocxStyle.NORMAL, 11, io.github.kairi99.scanner.word.DocxAlign.LEFT)))
            override fun watermarkPng(spec: WatermarkSpec): ByteArray = error("no watermark")
        }
        val docs = object : Documents {
            override fun open(uri: String): OutputStream = error("not saving")
            override fun delete(uri: String): Boolean = error("not saving")
            override fun listNames(tree: String): Set<String> = emptySet()
            override fun create(tree: String, name: String, mime: String): String = error("not saving")
        }
        val pages = List(2) { io.github.kairi99.scanner.storage.StoredPage("p$it", "photo-$it.jpg", null) }
        try {
            val req = ExportRequest("d", "Lease", setOf(ExportFormat.PDF, ExportFormat.WORD, ExportFormat.IMAGE))
            val r = runBlocking {
                ExportRunner(source, { File(root, "s").also { it.mkdirs() } }, { DesktopSink() }, docs, kotlinx.coroutines.Dispatchers.Unconfined)
                    .build(req, pages, "Scan", false) {}
            } as BuildResult.Built
            val dir = r.session.dir
            assertThat(dir.list()!!.toList()).containsExactlyInAnyOrder("Lease.pdf", "Lease.docx", "Lease 1.jpg", "Lease 2.jpg")
            assertThat(dir.listFiles()!!.all { it.length() > 0 }).isTrue()
            assertThat(File(dir, "Lease.pdf").readBytes().decodeToString(0, 4)).isEqualTo("%PDF")
            val zip = java.util.zip.ZipInputStream(File(dir, "Lease.docx").inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
            assertThat(zip).contains("word/document.xml")
        } finally {
            root.deleteRecursively()
        }
    }
}
