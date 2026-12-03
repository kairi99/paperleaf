// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.nav.Routes
import io.github.kairi99.scanner.nav.WordAction
import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.storage.StoredArea
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.storage.StoredWordAreas
import io.github.kairi99.scanner.word.AreaKind
import io.github.kairi99.scanner.word.Detected
import io.github.kairi99.scanner.word.DocxAlign
import io.github.kairi99.scanner.word.DocxBlock
import io.github.kairi99.scanner.word.DocxPage
import io.github.kairi99.scanner.word.DocxStyle
import io.github.kairi99.scanner.word.PageImage
import io.github.kairi99.scanner.word.WordPageBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.awt.image.BufferedImage
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO

/** Word in the Export sheet: the flow, the .docx build through the runner, and the page builder. Fakes only, pure JVM. */
class WordExportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun page(i: Int) = StoredPage("p$i", "photo-$i.jpg", null)
    private val wm = WatermarkSpec("COPY", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT)
    private val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 6, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()

    private class WordSource : ExportSource {
        val wordPages = mutableListOf<String>()
        val pngFor = mutableListOf<WatermarkSpec>()
        var onPage: (Int) -> Unit = {}
        override suspend fun image(page: StoredPage, watermark: WatermarkSpec?) = error("not used")
        override fun pdfPage(page: StoredPage, watermark: WatermarkSpec?) = error("not used")
        override suspend fun wordPage(page: StoredPage): DocxPage {
            wordPages += page.id; onPage(wordPages.size)
            return DocxPage(210.0, 297.0, listOf(DocxBlock.Paragraph("Text of ${page.id}", DocxStyle.NORMAL, 11, DocxAlign.LEFT)))
        }
        lateinit var pngBytes: ByteArray
        override fun watermarkPng(spec: WatermarkSpec): ByteArray { pngFor += spec; return pngBytes }
    }

    private class Docs : Documents {
        val data = linkedMapOf<String, ByteArrayOutputStream>()
        val deleted = mutableListOf<String>()
        override fun open(uri: String): OutputStream = data.getOrPut(uri) { ByteArrayOutputStream() }
        override fun delete(uri: String): Boolean { deleted += uri; data.remove(uri); return true }
        override fun listNames(tree: String) = emptySet<String>()
        override fun create(tree: String, name: String, mime: String) = error("not used")
    }

    private val source = WordSource().also { it.pngBytes = png }
    private val docs = Docs()
    private val sessions get() = File(tmp.root, "exports")
    private fun sessionFiles() = sessions.walkTopDown().filter { it.isFile }.toList()
    private fun vm(n: Int = 3) = ExportViewModel(
        ExportRunner(source, { File(sessions, UUID.randomUUID().toString()).also { it.mkdirs() } }, { error("no pdf") }, docs, Dispatchers.Unconfined),
        { StoredDocument(id = "d", name = "Lease", createdAt = 0, pages = List(n) { page(it + 1) }) },
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    ).also { it.load() }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z -> generateSequence { z.nextEntry }.forEach { out[it.name] = z.readBytes() } }
        return out
    }

    // ------------------------------------------------------------ brief's tests

    @Test fun wordGoesThroughCheckScreen() {
        // Word first opens Check Word file (without the picker or a build); the other formats go straight on.
        assertThat(exportStep(setOf(ExportFormat.WORD), WordAction.SAVE, wordChecked = false)).isEqualTo(ExportStep.CHECK_WORD)
        assertThat(exportStep(setOf(ExportFormat.WORD), WordAction.SHARE, wordChecked = false)).isEqualTo(ExportStep.CHECK_WORD)
        assertThat(exportStep(setOf(ExportFormat.WORD), WordAction.SAVE, wordChecked = true)).isEqualTo(ExportStep.PICK_FILE)
        assertThat(exportStep(setOf(ExportFormat.WORD), WordAction.SHARE, wordChecked = true)).isEqualTo(ExportStep.BUILD)
        assertThat(exportStep(setOf(ExportFormat.PDF), WordAction.SAVE, wordChecked = false)).isEqualTo(ExportStep.PICK_FILE)
        assertThat(exportStep(setOf(ExportFormat.IMAGE), WordAction.SHARE, wordChecked = false)).isEqualTo(ExportStep.BUILD)
        assertThat(Routes.word("d1", WordAction.SAVE)).isEqualTo("word/d1?action=save")
        assertThat(Routes.word("d1", WordAction.SHARE)).isEqualTo("word/d1?action=share")
        assertThat(source.wordPages).isEmpty()
    }

    @Test fun wordInSetOpensCheckWordFirst() {
        val set = setOf(ExportFormat.PDF, ExportFormat.WORD, ExportFormat.IMAGE)
        assertThat(exportStep(set, WordAction.SAVE, wordChecked = false)).isEqualTo(ExportStep.CHECK_WORD)
        assertThat(exportStep(set, WordAction.SHARE, wordChecked = false)).isEqualTo(ExportStep.CHECK_WORD)
        assertThat(exportStep(set, WordAction.SAVE, wordChecked = true)).isEqualTo(ExportStep.PICK_FILE)
        assertThat(exportStep(setOf(ExportFormat.PDF, ExportFormat.IMAGE), WordAction.SAVE, wordChecked = false)).isEqualTo(ExportStep.PICK_FILE)
        assertThat(showWordWatermarkNote(set, wm)).isTrue()
        assertThat(source.wordPages).isEmpty()
    }

    @Test fun wordSaveUsesDocxMime() {
        assertThat(ExportFormat.WORD.ext).isEqualTo("docx")
        assertThat(ExportFormat.WORD.mime).isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        val vm = vm(); vm.name = "My file"; vm.formats = setOf(ExportFormat.WORD)
        assertThat(vm.fileName).isEqualTo("My file.docx")
        vm.onPicked("content://picked/My file.docx")
        val saved = vm.saved!!
        assertThat(saved.files.single().mime).isEqualTo(ExportFormat.WORD.mime)
        assertThat(saved.files.single().name).isEqualTo("My file.docx")
        val entries = zipEntries(docs.data["content://picked/My file.docx"]!!.toByteArray())
        assertThat(entries).containsKey("word/document.xml")
        assertThat(String(entries["word/document.xml"]!!)).contains("Text of p1").contains("Text of p3")
        // Share sends the same type
        val s = vm(); s.formats = setOf(ExportFormat.WORD); s.share()
        assertThat(s.shareRequest!!.mime).isEqualTo(ExportFormat.WORD.mime)
        assertThat(s.shareRequest!!.files.single().name).endsWith(".docx")
    }

    @Test fun wordCancelLeavesNoFile() {
        val vm = vm(5); val picked = "content://picked/Lease.docx"
        docs.data[picked] = ByteArrayOutputStream()
        vm.formats = setOf(ExportFormat.WORD)
        source.onPage = { if (it == 2) vm.cancel() } // between pages: page 3 is never read
        vm.onPicked(picked)
        assertThat(source.wordPages).containsExactly("p1", "p2")
        assertThat(vm.saved).isNull(); assertThat(vm.error).isNull(); assertThat(vm.progress).isNull(); assertThat(vm.shareRequest).isNull()
        assertThat(sessionFiles()).isEmpty()
        assertThat(docs.deleted).containsExactly(picked) // the empty file the picker made is removed
        assertThat(docs.data).isEmpty()
    }

    @Test fun wordWatermarkNoteShown() {
        assertThat(showWordWatermarkNote(setOf(ExportFormat.WORD), wm)).isTrue()
        assertThat(showWordWatermarkNote(setOf(ExportFormat.WORD), null)).isFalse()
        assertThat(showWordWatermarkNote(setOf(ExportFormat.PDF), wm)).isFalse()
        assertThat(showWordWatermarkNote(setOf(ExportFormat.IMAGE), wm)).isFalse()
        val en = File("src/main/res/values/strings.xml").readText(); val es = File("src/main/res/values-es/strings.xml").readText()
        assertThat(en).contains(">In Word, a large picture can cover the watermark.<")
        assertThat(es).contains(">En Word, una imagen grande puede tapar la marca de agua.<")
        assertThat(en).contains("Preparing Word… page %1\$d of\\u00A0%2\$d"); assertThat(es).contains("Preparando Word… página %1\$d de\\u00A0%2\$d")
    }

    // ------------------------------------------------------------ more

    @Test fun wordWatermarkPngPassedToWriter() {
        val vm = vm(2); vm.formats = setOf(ExportFormat.WORD); vm.watermark = wm
        vm.onPicked("content://x.docx")
        assertThat(source.pngFor).containsExactly(wm)
        val entries = zipEntries(docs.data["content://x.docx"]!!.toByteArray())
        assertThat(entries["word/media/watermark.png"]).isEqualTo(png)
        // no watermark: no PNG is made and none is written
        val plain = vm(2); plain.formats = setOf(ExportFormat.WORD); source.pngFor.clear()
        plain.onPicked("content://y.docx")
        assertThat(source.pngFor).isEmpty()
        assertThat(zipEntries(docs.data["content://y.docx"]!!.toByteArray())).doesNotContainKey("word/media/watermark.png")
    }

    @Test fun fileNameAndWatermarkSurviveCheckScreen() {
        val vm = vm(); vm.name = "Flat lease"; vm.formats = setOf(ExportFormat.WORD); vm.watermark = wm; vm.searchable = false
        // Going to Check Word file and back touches nothing in the view model (only the sheet's close calls reset).
        assertThat(exportStep(vm.formats, WordAction.SAVE, wordChecked = false)).isEqualTo(ExportStep.CHECK_WORD)
        assertThat(vm.name).isEqualTo("Flat lease"); assertThat(vm.watermark).isEqualTo(wm); assertThat(vm.formats).containsExactly(ExportFormat.WORD)
        vm.onPicked("content://p.docx")
        assertThat(vm.saved!!.files.single().name).isEqualTo("Flat lease.docx")
        assertThat(source.pngFor).containsExactly(wm)
    }

    // ------------------------------------------------------------ the page builder

    private class Img : PageImage {
        override val widthMm = 210.0; override val heightMm = 297.0
        var released = false
        override fun crop(box: List<Double>) = DocxBlock.Picture(byteArrayOf(1), 10, 10, 0.0)
        override fun release() { released = true }
    }

    private class Calls { var ocr = 0; var detect = 0; var rendered = 0; val img = mutableListOf<Img>(); val saved = mutableListOf<Pair<String, StoredWordAreas>>() }

    private val words = listOf(OcrWord("Hello", listOf(0.1, 0.1, 0.3, 0.14)), OcrWord("world", listOf(0.32, 0.1, 0.5, 0.14)))
    private fun builder(c: Calls) = WordPageBuilder(
        recognise = { c.ocr++; PageText(words, "Hello world") },
        detect = { c.detect++; listOf(Detected(AreaKind.TEXT, 0.9, listOf(0.05, 0.05, 0.6, 0.3)), Detected(AreaKind.PICTURE, 0.9, listOf(0.1, 0.5, 0.9, 0.9))) },
        saveAreas = { p, a -> c.saved += p.id to a },
        render = { c.rendered++; Img().also { c.img += it } },
    )

    @Test fun wordBuildUsesFreshAreasWithoutDetecting() = runBlocking<Unit> {
        val base = page(1)
        val fresh = base.copy(wordAreas = StoredWordAreas(editKey(base), listOf(
            StoredArea(listOf(0.05, 0.05, 0.6, 0.3), "TEXT", true), StoredArea(listOf(0.1, 0.5, 0.9, 0.9), "PICTURE", false))))
        val c = Calls()
        val out = builder(c).build(fresh)
        assertThat(c.detect).isZero(); assertThat(c.saved).isEmpty()
        assertThat(out.blocks).hasSize(2)
        assertThat((out.blocks[0] as DocxBlock.Paragraph).text).isEqualTo("Hello world")
        assertThat((out.blocks[1] as DocxBlock.Picture).relWidth).isEqualTo(0.8)
        assertThat(out.widthMm).isEqualTo(210.0)
        assertThat(c.img.single().released).isTrue()
    }

    @Test fun wordBuildDetectsStalePagesAndSavesAreas() = runBlocking<Unit> {
        val base = page(1)
        val stale = base.copy(wordAreas = StoredWordAreas("old-key", listOf(StoredArea(listOf(0.0, 0.0, 1.0, 1.0), "PICTURE", false))))
        for (p in listOf(base, stale)) {
            val c = Calls()
            val out = builder(c).build(p)
            assertThat(c.detect).isEqualTo(1); assertThat(c.ocr).isEqualTo(1)
            val (id, areas) = c.saved.single()
            assertThat(id).isEqualTo("p1"); assertThat(areas.geometryKey).isEqualTo(editKey(p))
            assertThat(areas.areas.map { it.kind }).containsExactly("TEXT", "PICTURE")
            assertThat(out.blocks.map { it::class.simpleName }).containsExactly("Paragraph", "Picture")
            assertThat(c.img.single().released).isTrue()
        }
    }

    @Test fun exportNeverChangesScanExceptAreas() = runBlocking<Unit> {
        val p = page(1); val before = p.copy()
        val c = Calls()
        builder(c).build(p)
        assertThat(p).isEqualTo(before)
        // the only write the build makes is the page's area choices
        assertThat(c.saved).hasSize(1)
        // a failing area save does not lose the file
        val b = WordPageBuilder({ PageText(words, "") }, { emptyList() }, { _, _ -> error("disk full") }, { Img() })
        assertThat(b.build(p).blocks).isNotEmpty()
    }
}
