// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import org.assertj.core.api.Assertions.assertThat
import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory

class DocxWriterTest {
    private fun img(format: String, argb: Boolean = false): ByteArray {
        val im = BufferedImage(40, 20, if (argb) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        im.createGraphics().apply { color = Color.RED; fillRect(0, 0, 20, 20); dispose() }
        return ByteArrayOutputStream().also { ImageIO.write(im, format, it) }.toByteArray()
    }

    private val jpeg = img("jpg")
    private fun pic(rel: Double = 0.5) = DocxBlock.Picture(jpeg, 40, 20, rel)
    private fun para(t: String, style: DocxStyle = DocxStyle.NORMAL) = DocxBlock.Paragraph(t, style, 11, DocxAlign.LEFT)
    private fun page(vararg b: DocxBlock, w: Double = 210.0, h: Double = 297.0) = DocxPage(w, h, b.toList())

    private fun write(pages: List<DocxPage>, wm: ByteArray? = null): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        DocxWriter().write(out, pages, wm)
        val m = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z ->
            generateSequence { z.nextEntry }.forEach { m[it.name] = z.readBytes() }
        }
        return m
    }

    private fun doc(parts: Map<String, ByteArray>) = parts.getValue("word/document.xml").decodeToString()

    @Test fun docxIsValidZipWithRequiredParts() {
        val p = write(listOf(page(para("hola"), pic())), img("png", true))
        assertThat(p.keys).contains(
            "[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/styles.xml",
            "word/_rels/document.xml.rels", "word/media/image1.jpg", "word/header1.xml", "word/_rels/header1.xml.rels",
        )
        assertThat(p.keys.first()).isEqualTo("[Content_Types].xml")
        assertThat(write(listOf(page(para("x")))).keys).doesNotContain("word/header1.xml")
    }

    @Test fun invalidXmlCharactersRemoved() {
        val bad = "a\u0000b\u000Bc\uD800d\uDC00e\uFFFEf & <g> \"h\" 'i' \uD83D\uDE00"
        val d = doc(write(listOf(page(para(bad)))))
        assertThat(d).contains("abcdef &amp; &lt;g&gt; &quot;h&quot; &apos;i&apos; \uD83D\uDE00")
        assertThat(d).doesNotContain("\u0000")
    }

    @Test fun spanishTextKept() {
        val d = doc(write(listOf(page(para("año ¿Dónde? pingüino")))))
        assertThat(d).contains("año ¿Dónde? pingüino")
    }

    @Test fun headingsUseHeadingStyles() {
        val d = doc(write(listOf(page(para("T", DocxStyle.TITLE), para("U", DocxStyle.H1), para("V", DocxStyle.H2), para("W")))))
        assertThat(d).contains("<w:pStyle w:val=\"Title\"/>")
        assertThat(d).contains("<w:pStyle w:val=\"Heading1\"/>")
        assertThat(d).contains("<w:pStyle w:val=\"Heading2\"/>")
        assertThat(d).contains("<w:pStyle w:val=\"Normal\"/>")
        assertThat(write(listOf(page(para("x")))).getValue("word/styles.xml").decodeToString()).contains("w:styleId=\"Heading2\"")
    }

    @Test fun picturesInReadingOrder() {
        val d = doc(write(listOf(page(para("before"), pic(), para("after")))))
        assertThat(d.indexOf("before")).isLessThan(d.indexOf("<w:drawing>"))
        assertThat(d.indexOf("<w:drawing>")).isLessThan(d.indexOf("after"))
    }

    @Test fun eachScanPageStartsNewPage() {
        val d = doc(write(listOf(page(para("one")), page(para("two")), page(para("three")))))
        assertThat(Regex("<w:br w:type=\"page\"/>").findAll(d).count()).isEqualTo(2)
        assertThat(d.indexOf("one")).isLessThan(d.indexOf("<w:br w:type=\"page\"/>"))
        assertThat(d.indexOf("<w:br w:type=\"page\"/>")).isLessThan(d.indexOf("two"))
    }

    @Test fun differentPageSizesGetSectionBreaks() {
        val d = doc(write(listOf(page(para("one")), page(para("two"), w = 100.0, h = 150.0))))
        assertThat(d).doesNotContain("w:type=\"page\"")
        assertThat(Regex("<w:sectPr>").findAll(d).count()).isEqualTo(2)
    }

    @Test fun watermarkInHeaderBehindText() {
        val p = write(listOf(page(para("x"))), img("png", true))
        val h = p.getValue("word/header1.xml").decodeToString()
        assertThat(h).contains("<wp:anchor")
        assertThat(h).contains("behindDoc=\"1\"")
        assertThat(h).contains("<wp:align>center</wp:align>")
        assertThat(p.getValue("word/_rels/header1.xml.rels").decodeToString()).contains("media/watermark.png")
        assertThat(doc(p)).contains("<w:headerReference")
        assertThat(p.keys).contains("word/media/watermark.png")
    }

    @Test fun pictureWidthCappedAtTextWidth() {
        // A4 with 20 mm margins: text width 170 mm = 6120000 EMU
        val d = doc(write(listOf(page(pic(1.0), pic(0.5)))))
        val cx = Regex("<wp:extent cx=\"(\\d+)\"").findAll(d).map { it.groupValues[1].toLong() }.toList()
        assertThat(cx[0]).isEqualTo(6_120_000L)
        assertThat(cx[1]).isEqualTo(3_780_000L) // 0.5 of the 210 mm page, under the cap
        val cy = Regex("<wp:extent cx=\"\\d+\" cy=\"(\\d+)\"").find(d)!!.groupValues[1].toLong()
        assertThat(cy).isEqualTo(3_060_000L) // keeps the 2:1 aspect
    }

    @Test fun allPartsParseAsXml() {
        val p = write(listOf(page(para("a&b"), pic()), page(para("c"))), img("png", true))
        for ((name, bytes) in p) if (name.endsWith(".xml") || name.endsWith(".rels")) {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        }
    }

    // ---- blocksFor ----
    private fun w(t: String, x0: Double, y0: Double, x1: Double, h: Double = 0.02) = OcrWord(t, listOf(x0, y0, x1, y0 + h), 95f)
    private fun area(kind: AreaKind, words: List<OcrWord>, box: List<Double> = listOf(0.1, 0.1, 0.9, 0.9), asText: Boolean = true) =
        WordArea(box, kind, asText, words)
    private fun blocks(vararg a: WordArea) =
        blocksFor(PageAreas(a.toList(), emptySet()), PageText(emptyList(), ""), 210.0) { b -> pic((b[2] - b[0])) }

    private fun lw(t: String, y0: Double, conf: Float) = OcrWord(t, listOf(0.1, y0, 0.5, y0 + 0.02), conf)
    private val textBox = listOf(0.1, 0.1, 0.9, 0.9)

    @Test fun uncertainLineSplitsParagraphInOrder() {
        val b = blocks(area(AreaKind.TEXT, listOf(lw("before", 0.10, 95f), lw("scrawl", 0.13, 30f), lw("after", 0.16, 95f))))
        assertThat(b.map { it::class }).containsExactly(DocxBlock.Paragraph::class, DocxBlock.Picture::class, DocxBlock.Paragraph::class)
        assertThat((b[0] as DocxBlock.Paragraph).text).isEqualTo("before")
        assertThat((b[2] as DocxBlock.Paragraph).text).isEqualTo("after")
    }

    @Test fun confidentLinesStayText() {
        val b = blocks(area(AreaKind.TEXT, listOf(lw("one", 0.10, 95f), lw("two", 0.13, LINE_PICTURE_LIMIT))))
        assertThat(b).allMatch { it is DocxBlock.Paragraph }
    }

    @Test fun adjacentUncertainLinesMakeOnePicture() {
        val boxes = mutableListOf<List<Double>>()
        val b = blocksFor(PageAreas(listOf(area(AreaKind.TEXT, listOf(lw("a", 0.10, 20f), lw("b", 0.13, 30f), lw("c", 0.16, 95f)), box = listOf(0.0, 0.0, 1.0, 1.0))), emptySet()),
            PageText(emptyList(), ""), 210.0) { boxes += it; pic(it[2] - it[0]) }
        assertThat(b.map { it::class }).containsExactly(DocxBlock.Picture::class, DocxBlock.Paragraph::class)
        assertThat(boxes).hasSize(1)
        // words span y 0.10..0.15, height 0.02, pad 0.005
        assertThat(boxes[0][1]).isEqualTo(0.095, org.assertj.core.data.Offset.offset(1e-9))
        assertThat(boxes[0][3]).isEqualTo(0.155, org.assertj.core.data.Offset.offset(1e-9))
        assertThat((b[0] as DocxBlock.Picture).relWidth).isEqualTo(boxes[0][2] - boxes[0][0], org.assertj.core.data.Offset.offset(1e-9))
    }

    @Test fun linePictureStaysInsideArea() {
        val boxes = mutableListOf<List<Double>>()
        val a = area(AreaKind.TEXT, listOf(OcrWord("x", listOf(0.1, 0.1, 0.5, 0.12), 10f)), box = listOf(0.1, 0.1, 0.5, 0.12))
        blocksFor(PageAreas(listOf(a), emptySet()), PageText(emptyList(), ""), 210.0) { boxes += it; pic() }
        assertThat(boxes.single()).isEqualTo(listOf(0.1, 0.1, 0.5, 0.12))
    }

    @Test fun pictureAreaUnchanged() {
        val b = blocks(area(AreaKind.TEXT, listOf(lw("x", 0.10, 10f)), asText = false))
        assertThat(b).hasSize(1)
        assertThat((b[0] as DocxBlock.Picture).relWidth).isEqualTo(0.8, org.assertj.core.data.Offset.offset(1e-9))
    }

    @Test fun hyphenatedLinesJoin() {
        val b = blocks(area(AreaKind.TEXT, listOf(w("inter-", 0.1, 0.10, 0.3), w("national", 0.1, 0.13, 0.4), w("law", 0.45, 0.13, 0.5))))
        assertThat(b.map { (it as DocxBlock.Paragraph).text }).containsExactly("international law")
    }

    @Test fun sentenceEndStartsNewParagraph() {
        val b = blocks(area(AreaKind.TEXT, listOf(w("First.", 0.1, 0.10, 0.3), w("Second", 0.1, 0.13, 0.3), w("goes", 0.35, 0.13, 0.4), w("on", 0.1, 0.16, 0.15))))
        assertThat(b.map { (it as DocxBlock.Paragraph).text }).containsExactly("First.", "Second goes on")
    }

    @Test fun centredParagraphCentred() {
        val b = blocks(area(AreaKind.TEXT, listOf(w("Hola", 0.4, 0.1, 0.6)), box = listOf(0.1, 0.1, 0.9, 0.2)))
        assertThat((b.single() as DocxBlock.Paragraph).align).isEqualTo(DocxAlign.CENTER)
    }

    @Test fun rightAlignedAndLeft() {
        val r = blocks(area(AreaKind.TEXT, listOf(w("Fecha", 0.7, 0.1, 0.9)), box = listOf(0.1, 0.1, 0.9, 0.2)))
        assertThat((r.single() as DocxBlock.Paragraph).align).isEqualTo(DocxAlign.RIGHT)
        val l = blocks(area(AreaKind.TEXT, listOf(w("Hola", 0.1, 0.1, 0.3)), box = listOf(0.1, 0.1, 0.9, 0.2)))
        assertThat((l.single() as DocxBlock.Paragraph).align).isEqualTo(DocxAlign.LEFT)
    }

    @Test fun stylesAndPicturesFromAreas() {
        val body = (0 until 6).map { w("x$it.", 0.1, 0.3 + it * 0.04, 0.2) }
        val b = blocks(
            area(AreaKind.TITLE, listOf(w("Big", 0.1, 0.02, 0.3, 0.04))),
            area(AreaKind.HEADING, listOf(w("Head", 0.1, 0.08, 0.3, 0.03))),
            area(AreaKind.HEADING, listOf(w("Small", 0.1, 0.12, 0.3, 0.02))),
            area(AreaKind.TEXT, body),
            area(AreaKind.TABLE, emptyList(), listOf(0.1, 0.5, 0.6, 0.7), asText = false),
            area(AreaKind.TEXT, listOf(w("hw", 0.1, 0.8, 0.2)), asText = false),
        )
        val ps = b.filterIsInstance<DocxBlock.Paragraph>()
        assertThat(ps.take(3).map { it.style to it.sizePt }).containsExactly(
            DocxStyle.TITLE to 20, DocxStyle.H1 to 16, DocxStyle.H2 to 13)
        assertThat(ps[3].style).isEqualTo(DocxStyle.NORMAL)
        assertThat(ps[3].sizePt).isEqualTo(11)
        val pics = b.filterIsInstance<DocxBlock.Picture>()
        assertThat(pics.map { it.relWidth }).containsExactly(0.5, 0.8)
    }

    // ---- LibreOffice ----
    @Test fun libreOfficeOpensTheSample() {
        val soffice = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "soffice") }.firstOrNull { it.canExecute() }
        assumeTrue("soffice not on PATH", soffice != null)
        val dir = File(System.getProperty("java.io.tmpdir"), "docx-lo-${System.nanoTime()}").apply { mkdirs() }
        val file = File(System.getenv("DOCX_SAMPLE") ?: File(dir, "sample.docx").path) // DOCX_SAMPLE keeps a copy to open by hand
        file.parentFile.mkdirs()
        val wm = ByteArrayOutputStream().also {
            val im = BufferedImage(600, 850, BufferedImage.TYPE_INT_ARGB)
            im.createGraphics().apply {
                color = Color(128, 128, 128, 90); font = font.deriveFont(90f); drawString("BORRADOR", 80, 430); dispose()
            }
            ImageIO.write(im, "png", it)
        }.toByteArray()
        file.outputStream().use {
            DocxWriter().write(it, listOf(
                page(para("Título del informe", DocxStyle.H1), para("año ¿Dónde? pingüino"), pic()),
                page(para("Segunda página")),
            ), wm)
        }
        val proc = ProcessBuilder(soffice!!.path, "--headless", "--norestore", "-env:UserInstallation=file://${dir.path}/lo-profile",
            "--convert-to", "pdf", "--outdir", dir.path, file.path).redirectErrorStream(true).start()
        try {
            val out = proc.inputStream.bufferedReader().readText()
            assertThat(proc.waitFor(60, TimeUnit.SECONDS)).isTrue()
            val pdf = File(dir, file.nameWithoutExtension + ".pdf")
            assertThat(pdf.exists()).`as`("pdf exists, soffice said: $out").isTrue()
            PDDocument.load(pdf).use { d ->
                assertThat(d.numberOfPages).isEqualTo(2)
                val text = PDFTextStripper().getText(d)
                for (s in listOf("año", "¿Dónde?", "pingüino", "Título del informe")) assertThat(text).contains(s)
            }
        } finally {
            proc.destroyForcibly().waitFor()
            dir.deleteRecursively()
        }
    }

    @Test fun linePictureDocxOpensInLibreOffice() {
        val soffice = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "soffice") }.firstOrNull { it.canExecute() }
        assumeTrue("soffice not on PATH", soffice != null)
        val dir = File("build/tmp/line-picture-lo").apply { deleteRecursively(); mkdirs() }.absoluteFile
        val file = File(dir, "line-picture.docx")
        val b = blocks(area(AreaKind.TEXT, listOf(lw("firstconfident", 0.10, 95f), lw("scrawl", 0.13, 30f), lw("lastconfident", 0.16, 95f))))
        assertThat(b.map { it::class }).containsExactly(DocxBlock.Paragraph::class, DocxBlock.Picture::class, DocxBlock.Paragraph::class)
        file.outputStream().use { DocxWriter().write(it, listOf(DocxPage(210.0, 297.0, b)), null) }
        val proc = ProcessBuilder(soffice!!.path, "--headless", "--norestore", "-env:UserInstallation=file://${dir.path}/lo-profile",
            "--convert-to", "pdf", "--outdir", dir.path, file.path).redirectErrorStream(true).start()
        try {
            val out = proc.inputStream.bufferedReader().readText()
            assertThat(proc.waitFor(60, TimeUnit.SECONDS)).isTrue()
            val pdf = File(dir, "line-picture.pdf")
            assertThat(pdf.length()).`as`("pdf, soffice said: $out").isGreaterThan(0)
            PDDocument.load(pdf).use { d ->
                assertThat(d.numberOfPages).isEqualTo(1)
                val text = PDFTextStripper().getText(d)
                assertThat(text).contains("firstconfident", "lastconfident")
                assertThat(text.indexOf("firstconfident")).isLessThan(text.indexOf("lastconfident"))
                assertThat(text).doesNotContain("scrawl") // it is a picture, not text
            }
        } finally {
            proc.destroyForcibly().waitFor()
        }
    }

    @Test fun placedSignatureIsAnAnchoredPngInFrontOfText() {
        val png = img("png", argb = true)
        val sg = DocxSignature(png, listOf(0.5, 0.8, 0.8, 0.9))
        val parts = write(listOf(DocxPage(210.0, 297.0, listOf(para("Hola")), listOf(sg, DocxSignature(png, listOf(0.9, 0.1, 0.2, 0.2))))))
        val xml = doc(parts)
        assertThat(xml).contains("<wp:anchor").contains("behindDoc=\"0\"").contains("r:embed=\"rIdSig1\"")
        assertThat(xml).contains("<wp:posOffset>${Math.round(210.0 * (170.0 / 210.0) * 0.5 * 36000)}</wp:posOffset>")
        assertThat(xml).doesNotContain("rIdSig2") // an invalid box is skipped, never written
        assertThat(parts.getValue("word/media/signature1.png")).isEqualTo(png)
        assertThat(parts.getValue("word/_rels/document.xml.rels").decodeToString()).contains("media/signature1.png")
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(parts.getValue("word/document.xml"))) // well-formed
        // a page with only a signature still gets a paragraph to hold it; no signatures means no anchors
        assertThat(doc(write(listOf(DocxPage(210.0, 297.0, emptyList(), listOf(sg)))))).contains("<wp:anchor")
        assertThat(doc(write(listOf(page(para("Hola")))))).doesNotContain("<wp:anchor")
    }

    @Test fun signatureAnchoredToContentFrame() {
        val sg = DocxSignature(img("png", argb = true), listOf(0.5, 0.8, 0.8, 0.9))
        val xml = doc(write(listOf(DocxPage(200.0, 300.0, listOf(para("Hola")), listOf(sg)))))
        val k = 160.0 / 200.0 // text width / page width with 20 mm margins
        fun e(mm: Double) = Math.round(mm * 36000)
        assertThat(xml).contains("<wp:positionH relativeFrom=\"margin\"><wp:posOffset>${e(200 * k * 0.5)}</wp:posOffset>")
        assertThat(xml).contains("<wp:positionV relativeFrom=\"margin\"><wp:posOffset>${e(300 * k * 0.8)}</wp:posOffset>")
        assertThat(xml).contains("<wp:extent cx=\"${e(200 * k * 0.3)}\" cy=\"${e(300 * k * 0.1)}\"/>")
    }

    @Test fun signatureLandsOnThePictureInLibreOffice() {
        val soffice = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "soffice") }.firstOrNull { it.canExecute() }
        assumeTrue("soffice not on PATH", soffice != null)
        val dir = File("build/tmp/signature-lo").apply { deleteRecursively(); mkdirs() }.absoluteFile
        val file = File(dir, "sig.docx")
        val sig = ByteArrayOutputStream().also {
            val im = BufferedImage(60, 20, BufferedImage.TYPE_INT_ARGB)
            im.createGraphics().apply { color = Color.BLACK; fillRect(0, 0, 60, 20); dispose() }
            ImageIO.write(im, "png", it)
        }.toByteArray()
        val box = listOf(0.6, 0.7, 0.9, 0.8)
        // a white full-width picture, so any dark pixel is the signature
        val white = ByteArrayOutputStream().also {
            val im = BufferedImage(210, 297, BufferedImage.TYPE_INT_RGB)
            im.createGraphics().apply { color = Color.WHITE; fillRect(0, 0, 210, 297); dispose() }
            ImageIO.write(im, "jpg", it)
        }.toByteArray()
        file.outputStream().use { DocxWriter().write(it, listOf(DocxPage(210.0, 297.0, listOf(DocxBlock.Picture(white, 210, 297, 1.0)), listOf(DocxSignature(sig, box)))), null) }
        val proc = ProcessBuilder(soffice!!.path, "--headless", "--norestore", "-env:UserInstallation=file://${dir.path}/lo-profile",
            "--convert-to", "pdf", "--outdir", dir.path, file.path).redirectErrorStream(true).start()
        try {
            val out = proc.inputStream.bufferedReader().readText()
            assertThat(proc.waitFor(60, TimeUnit.SECONDS)).isTrue()
            val pdf = File(dir, "sig.pdf")
            assertThat(pdf.length()).`as`("pdf, soffice said: $out").isGreaterThan(0)
            PDDocument.load(pdf).use { d ->
                val im = org.apache.pdfbox.rendering.PDFRenderer(d).renderImageWithDPI(0, 72f)
                // the picture fills the text area: its frame is the page scaled by k, offset by the margin
                val k = (210.0 - 40) / 210; val m = 20 / 25.4 * 72
                val sx = im.width / 210.0; val sy = im.height / 297.0
                var x0 = im.width; var y0 = im.height; var x1 = -1; var y1 = -1
                for (y in 0 until im.height) for (x in 0 until im.width) if ((im.getRGB(x, y) and 0xFF) < 80) {
                    x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
                }
                assertThat(x1).`as`("dark pixels found").isGreaterThan(0)
                val tol = 4
                assertThat(x0.toDouble()).isBetween(m + box[0] * 210 * k * sx - tol, m + box[0] * 210 * k * sx + tol)
                assertThat(x1.toDouble()).isBetween(m + box[2] * 210 * k * sx - tol, m + box[2] * 210 * k * sx + tol)
                assertThat(y0.toDouble()).isBetween(m + box[1] * 297 * k * sy - tol, m + box[1] * 297 * k * sy + tol)
                assertThat(y1.toDouble()).isBetween(m + box[3] * 297 * k * sy - tol, m + box[3] * 297 * k * sy + tol)
            }
        } finally {
            proc.destroyForcibly().waitFor()
        }
    }
}
