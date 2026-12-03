// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.ocr.PageText
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/** Pure-JVM tests of the export logic: fakes for the renderer, the PDF library and the Android document layer. */
class ExportRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun page(i: Int) = StoredPage("p$i", "photo-$i.jpg", null)
    private fun doc(n: Int, name: String = "Lease") = StoredDocument(id = "d", name = name, createdAt = 0, pages = List(n) { page(it + 1) })

    private class FakeSink(val log: MutableList<String>) : PdfSink {
        var pages = 0
        override fun textWidth(text: String) = 500f * text.length
        override fun addPage(widthPt: Float, heightPt: Float, jpeg: ByteArray, runs: List<TextRun>) { pages++; log += "page ${String(jpeg)}" }
        var lockedWith: String? = null
        override fun protect(userPassword: CharArray) { lockedWith = String(userPassword) }
        override fun save(out: OutputStream) { out.write("PDF:${log.joinToString(",")}".toByteArray()) }
        override fun close() {}
    }

    private class FakeSource : ExportSource {
        val imageWatermarks = mutableListOf<WatermarkSpec?>()
        val pdfWatermarks = mutableListOf<WatermarkSpec?>()
        var imageCalls = 0
        var textCalls = 0
        var failOcrOn: Set<String> = emptySet()
        var onRender: (Int) -> Unit = {}
        var rendered = 0
        var consumed: () -> Int = { 0 }
        var peakAlive = 0

        private fun render(page: StoredPage): PdfJpeg {
            rendered++
            peakAlive = maxOf(peakAlive, rendered - consumed())
            onRender(rendered)
            return PdfJpeg("jpeg-of-${page.id}".toByteArray(), 100, 140)
        }

        var wordCalls = 0
        override suspend fun wordPage(page: StoredPage): io.github.kairi99.scanner.word.DocxPage {
            wordCalls++; onRender(++rendered)
            return io.github.kairi99.scanner.word.DocxPage(210.0, 297.0, emptyList())
        }
        override fun watermarkPng(spec: WatermarkSpec): ByteArray = error("Word is tested in WordExportTest")
        override suspend fun image(page: StoredPage, watermark: WatermarkSpec?): PdfJpeg { imageCalls++; imageWatermarks += watermark; return render(page) }
        override fun pdfPage(page: StoredPage, watermark: WatermarkSpec?) = PdfPageInput(
            null,
            { pdfWatermarks += watermark; render(page) },
            { textCalls++; if (page.id in failOcrOn) throw IllegalStateException("ocr") else PageText(emptyList(), "") },
        )
    }

    private class FakeDocs : Documents {
        val data = linkedMapOf<String, ByteArrayOutputStream>()
        val opened = mutableListOf<String>()
        val created = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        var existing: Set<String> = emptySet()
        var failWriteAfter: Int? = null // the open stream throws once this many bytes are written
        var failClose = false
        var deleteWorks = true
        var onWrite: () -> Unit = {}
        var createFailsAt: Int? = null // the Nth create (1-based) fails, as when DocumentsContract.createDocument returns null
        var treeMissing = false
        override fun open(uri: String): OutputStream {
            opened += uri
            val bytes = data.getOrPut(uri) { ByteArrayOutputStream() }
            return object : OutputStream() {
                var n = 0
                override fun write(b: Int) { onWrite(); bytes.write(b); if (failWriteAfter?.let { ++n > it } == true) throw IOException("disk full") }
                override fun close() { if (failClose) throw IOException("close failed") }
            }
        }
        override fun delete(uri: String): Boolean { deleted += uri; if (deleteWorks) data.remove(uri); return deleteWorks }
        override fun listNames(tree: String): Set<String> { if (treeMissing) throw IOException("folder gone"); return existing }
        override fun create(tree: String, name: String, mime: String): String { if (createFailsAt == created.size + 1) throw IOException("create returned null"); val u = "$tree/$name"; created += u; data[u] = ByteArrayOutputStream(); return u }
    }

    private val source = FakeSource()
    private val docs = FakeDocs()
    private val sinks = mutableListOf<FakeSink>()
    private val sessions get() = File(tmp.root, "exports")
    private val log = mutableListOf<String>()

    private fun runner() = ExportRunner(
        source, { File(sessions, UUID.randomUUID().toString()).also { it.mkdirs() } }, { FakeSink(log).also { sinks += it } }, docs, Dispatchers.Unconfined,
    )

    private fun vm(d: StoredDocument = doc(3)) = ExportViewModel(runner(), { d }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)).also { it.load() }

    private fun sessionFiles() = sessions.walkTopDown().filter { it.isFile }.toList()

    @Test fun cancelMidExportLeavesNoSuccess() {
        val vm = vm(doc(5))
        vm.formats = setOf(ExportFormat.IMAGE)
        source.onRender = { if (it == 3) vm.cancel() }
        vm.onPicked("tree")
        assertThat(vm.saved).isNull()
        assertThat(vm.error).isNull()
        assertThat(vm.progress).isNull()
        assertThat(sessionFiles()).isEmpty()
        assertThat(docs.created).isEmpty() // cancelled while building: nothing was ever written to the phone
    }

    @Test fun failedSaveRemovesPartialFile() {
        val vm = vm()
        vm.formats = setOf(ExportFormat.IMAGE)
        docs.failWriteAfter = 5
        vm.onPicked("tree")
        assertThat(vm.saved).isNull()
        assertThat(vm.error).isEqualTo(ExportError(cleanupFailed = false))
        assertThat(docs.created).isNotEmpty()
        assertThat(docs.deleted).containsAll(docs.created)
        assertThat(docs.data).isEmpty()
        assertThat(vm.shareRequest).isNull()
        assertThat(sessionFiles()).isEmpty()
    }

    @Test fun cancelDuringBuildDeletesPickedFile() {
        val vm = vm(); val picked = "content://picked/Lease.pdf"
        docs.data[picked] = ByteArrayOutputStream() // the picker already made the empty file
        source.onRender = { if (it == 2) vm.cancel() }
        vm.onPicked(picked)
        assertThat(docs.deleted).containsExactly(picked)
        assertThat(docs.data).isEmpty()
        assertThat(vm.saved).isNull(); assertThat(vm.error).isNull(); assertThat(sessionFiles()).isEmpty()
        // cancelling the OCR question also removes it
        docs.data[picked] = ByteArrayOutputStream(); docs.deleted.clear(); source.onRender = {}; source.failOcrOn = setOf("p1")
        vm.onPicked(picked); vm.dismissAsk()
        assertThat(docs.deleted).containsExactly(picked)
    }

    @Test fun failedBuildDeletesPickedFile() {
        val vm = vm(); val picked = "content://picked/Lease.pdf"
        docs.data[picked] = ByteArrayOutputStream()
        source.onRender = { throw IllegalStateException("render failed") }
        vm.onPicked(picked)
        assertThat(vm.error).isEqualTo(ExportError(false)); assertThat(vm.saved).isNull()
        assertThat(docs.data).isEmpty()
        val stuck = vm(); docs.deleteWorks = false; docs.data[picked] = ByteArrayOutputStream()
        stuck.onPicked(picked)
        assertThat(stuck.error).isEqualTo(ExportError(true))
    }

    @Test fun cancelDuringSaveCleanupFailureIsReported() {
        val vm = vm(); val picked = "content://picked/Lease.pdf"
        docs.deleteWorks = false
        docs.onWrite = { vm.cancel() }
        vm.onPicked(picked)
        assertThat(vm.saved).isNull(); assertThat(vm.error).isEqualTo(ExportError(true))
    }

    @Test fun ocrPhaseReportedBeforeExport() {
        val seen = mutableListOf<Triple<Phase, Int, Int>>()
        val req = ExportRequest("d", "Lease", setOf(ExportFormat.PDF), searchable = true)
        kotlinx.coroutines.runBlocking { runner().build(req, doc(3).pages, "Lease", false) { seen += Triple(it.phase, it.page, it.total) } }
        assertThat(seen).containsExactly(
            Triple(Phase.RECOGNISING, 1, 3), Triple(Phase.RECOGNISING, 2, 3), Triple(Phase.RECOGNISING, 3, 3),
            Triple(Phase.EXPORTING, 1, 3), Triple(Phase.EXPORTING, 2, 3), Triple(Phase.EXPORTING, 3, 3),
        )
        // the sheet starts on the first phase, not on a flash of "Exporting"
        val vm = vm(); assertThat(vm.startPhase).isEqualTo(Phase.RECOGNISING)
        vm.searchable = false; assertThat(vm.startPhase).isEqualTo(Phase.EXPORTING)
        vm.searchable = true; vm.formats = setOf(ExportFormat.IMAGE); assertThat(vm.startPhase).isEqualTo(Phase.EXPORTING)
    }

    @Test fun previewSpecFollowsTheLocalState() {
        val d = WatermarkDraft("PRUEBA", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT)
        assertThat(d.spec()).isNull() // switch off: no watermark
        val on = d.withOn(true)
        assertThat(on.spec()).isEqualTo(WatermarkSpec("PRUEBA", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT))
        assertThat(on.copy(strength = WatermarkStrength.MEDIUM).spec()!!.strength).isEqualTo(WatermarkStrength.MEDIUM)
        assertThat(on.copy(position = WatermarkPosition.BOTTOM_RIGHT).spec()!!.position).isEqualTo(WatermarkPosition.BOTTOM_RIGHT)
        assertThat(on.withText(" Nuevo ").spec()!!.text).isEqualTo("Nuevo")
        assertThat(on.withText("  ").spec()).isNull()
    }

    @Test fun treeCreateReturnsNullShowsError() {
        val vm = vm(); vm.formats = setOf(ExportFormat.IMAGE)
        docs.createFailsAt = 2 // the first file was made, the second can't be
        vm.onPicked("tree")
        assertThat(vm.saved).isNull(); assertThat(vm.error).isEqualTo(ExportError(cleanupFailed = false))
        assertThat(docs.created).containsExactly("tree/Lease 1.jpg")
        assertThat(docs.deleted).containsExactly("tree/Lease 1.jpg"); assertThat(docs.data).isEmpty()
        assertThat(sessionFiles()).isEmpty()
        docs.createFailsAt = 1; docs.deleted.clear(); docs.created.clear()
        val first = vm(); first.formats = setOf(ExportFormat.IMAGE); first.onPicked("tree")
        assertThat(first.error).isNotNull(); assertThat(first.saved).isNull()
    }

    @Test fun missingTreeShowsError() {
        val vm = vm(); vm.formats = setOf(ExportFormat.IMAGE)
        docs.treeMissing = true
        vm.onPicked("tree")
        assertThat(vm.saved).isNull(); assertThat(vm.error).isEqualTo(ExportError(cleanupFailed = false))
        assertThat(docs.created).isEmpty(); assertThat(vm.progress).isNull(); assertThat(sessionFiles()).isEmpty()
        val single = vm(); docs.treeMissing = false; docs.failWriteAfter = 1 // the single-file path reports a failed write too
        single.onPicked("content://picked/Lease.pdf")
        assertThat(single.error).isNotNull(); assertThat(single.saved).isNull()
    }

    @Test fun failedDeleteSaysSo() {
        val vm = vm()
        vm.formats = setOf(ExportFormat.IMAGE)
        docs.failWriteAfter = 5
        docs.deleteWorks = false
        vm.onPicked("tree")
        assertThat(vm.saved).isNull()
        assertThat(vm.error).isEqualTo(ExportError(cleanupFailed = true))
    }

    @Test fun errorOnCloseIsAFailure() {
        val vm = vm()
        docs.failClose = true
        vm.onPicked("content://picked/Lease.pdf")
        assertThat(vm.saved).isNull()
        assertThat(vm.error).isNotNull()
        assertThat(docs.deleted).containsExactly("content://picked/Lease.pdf")
    }

    @Test fun shareAfterSaveUsesSavedFiles() {
        val vm = vm()
        vm.onPicked("content://picked/Lease.pdf")
        val saved = vm.saved!!
        val renders = source.rendered
        assertThat(String(docs.data.getValue("content://picked/Lease.pdf").toByteArray())).isEqualTo(saved.files.single().file.readText())
        vm.shareSaved()
        val req = vm.shareRequest!!
        assertThat(req.files).isEqualTo(saved.files.map { it.file })
        assertThat(req.mime).isEqualTo("application/pdf")
        assertThat(req.files.single().isFile).isTrue()
        assertThat(source.rendered).isEqualTo(renders) // no second export
        assertThat(req.files.single().parentFile.parentFile).isEqualTo(sessions) // from the session folder
    }

    @Test fun noShareAfterFailedSave() {
        val vm = vm()
        docs.failWriteAfter = 2
        vm.onPicked("content://picked/Lease.pdf")
        assertThat(vm.saved).isNull()
        vm.shareSaved()
        assertThat(vm.shareRequest).isNull()
    }

    @Test fun oneImageSavesAsFileManySaveToFolder() {
        val one = vm(doc(1)).also { it.formats = setOf(ExportFormat.IMAGE) }
        assertThat(one.needsFolder).isFalse()
        one.onPicked("content://picked/Lease.jpg")
        assertThat(docs.created).isEmpty()
        assertThat(docs.opened).containsExactly("content://picked/Lease.jpg")
        assertThat(one.saved).isNotNull()

        docs.opened.clear()
        val many = vm(doc(3)).also { it.formats = setOf(ExportFormat.IMAGE) }
        assertThat(many.needsFolder).isTrue()
        docs.existing = setOf("Lease 2.jpg") // never overwritten
        many.onPicked("tree")
        assertThat(docs.created).containsExactly("tree/Lease 1.jpg", "tree/Lease 2 (2).jpg", "tree/Lease 3.jpg")
        assertThat(String(docs.data.getValue("tree/Lease 2 (2).jpg").toByteArray())).isEqualTo("jpeg-of-p2")
        assertThat(many.saved!!.files.map { it.name }).containsExactly("Lease 1.jpg", "Lease 2 (2).jpg", "Lease 3.jpg")
        val pdf = vm(doc(3))
        assertThat(pdf.needsFolder).isFalse()
    }

    @Test fun pickerBackOutShowsNothing() {
        val vm = vm()
        vm.onPicked(null)
        assertThat(vm.progress).isNull(); assertThat(vm.saved).isNull(); assertThat(vm.error).isNull(); assertThat(vm.askMissing).isNull()
        assertThat(docs.opened).isEmpty(); assertThat(source.rendered).isEqualTo(0); assertThat(sessionFiles()).isEmpty()
    }

    @Test fun searchableOffSkipsOcr() {
        val vm = vm()
        vm.searchable = false
        vm.onPicked("content://picked/Lease.pdf")
        assertThat(source.textCalls).isEqualTo(0)
        assertThat(vm.saved).isNotNull()
        val on = vm(); on.onPicked("content://picked/b.pdf")
        assertThat(source.textCalls).isEqualTo(3)
    }

    @Test fun ocrMissingAsksThenContinues() {
        val vm = vm()
        source.failOcrOn = setOf("p2")
        vm.onPicked("content://picked/Lease.pdf")
        assertThat(vm.askMissing).isEqualTo(1)
        assertThat(vm.saved).isNull(); assertThat(docs.opened).isEmpty(); assertThat(sessionFiles()).isEmpty()
        vm.continueWithoutText()
        assertThat(vm.askMissing).isNull()
        assertThat(vm.saved).isNotNull()
        assertThat(docs.opened).containsExactly("content://picked/Lease.pdf")
        // and Cancel of the question changes nothing
        val again = vm(); again.onPicked("content://picked/x.pdf")
        assertThat(again.askMissing).isEqualTo(1)
        again.dismissAsk()
        assertThat(again.askMissing).isNull(); assertThat(again.saved).isNull(); assertThat(again.error).isNull()
    }

    @Test fun shareBuildsWithoutSaving() {
        val vm = vm()
        vm.share()
        val req = vm.shareRequest!!
        assertThat(req.files).hasSize(1)
        assertThat(req.files.single().name).isEqualTo("Lease.pdf")
        assertThat(req.files.single().isFile).isTrue()
        assertThat(vm.saved).isNull()
        assertThat(docs.opened).isEmpty(); assertThat(docs.created).isEmpty()
        vm.formats = setOf(ExportFormat.IMAGE)
        vm.shareHandled()
        vm.share()
        assertThat(vm.shareRequest!!.files.map { it.name }).containsExactly("Lease 1.jpg", "Lease 2.jpg", "Lease 3.jpg")
        assertThat(vm.shareRequest!!.mime).isEqualTo("image/jpeg")
        assertThat(sessionFiles()).hasSize(4) // a shared session is kept for the 24 hour clean-up
    }

    @Test fun watermarkPassedToEveryPage() {
        val wm = WatermarkSpec("Copy", WatermarkPosition.DIAGONAL, WatermarkStrength.LIGHT)
        val vm = vm(doc(4))
        vm.watermark = wm
        vm.share()
        assertThat(source.pdfWatermarks).containsExactly(wm, wm, wm, wm)
        vm.formats = setOf(ExportFormat.IMAGE)
        vm.share()
        assertThat(source.imageWatermarks).containsExactly(wm, wm, wm, wm)
        val fresh = vm(doc(2)); source.imageWatermarks.clear(); source.pdfWatermarks.clear()
        fresh.share()
        assertThat(source.pdfWatermarks).containsExactly(null, null)
    }

    @Test fun twentyPageExportHoldsAtMostTwoPages() {
        val vm = vm(doc(20))
        vm.formats = setOf(ExportFormat.IMAGE)
        source.consumed = { sessionFiles().size }
        vm.share()
        assertThat(source.rendered).isEqualTo(20)
        assertThat(source.peakAlive).isLessThanOrEqualTo(2)

        source.rendered = 0; source.peakAlive = 0
        val pdf = vm(doc(20)); pdf.searchable = false
        val before = sinks.size
        source.consumed = { sinks.getOrNull(before)?.pages ?: 0 }
        pdf.share()
        assertThat(source.rendered).isEqualTo(20)
        assertThat(source.peakAlive).isLessThanOrEqualTo(2)
    }

    @Test fun exportNeverChangesScan() {
        val store = DocumentStore(File(tmp.root, "app").also { it.mkdirs() }, { 1_000L }, newId = { UUID.randomUUID() })
        val created = store.create("Lease")
        repeat(3) { i -> store.addPage(created.id, { it.writeText("photo bytes $i") }, null) }
        fun snapshot() = File(tmp.root, "app").walkTopDown().filter { it.isFile }.associate { it.relativeTo(tmp.root).path to it.readBytes().toList() }
        val before = snapshot()
        assertThat(before).isNotEmpty()
        val d = store.get(created.id)
        val vm = ExportViewModel(runner(), { store.get(created.id) }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)).also { it.load() }
        vm.watermark = WatermarkSpec("X", WatermarkPosition.BOTTOM_RIGHT, WatermarkStrength.MEDIUM)
        vm.onPicked("content://picked/Lease.pdf")
        vm.formats = setOf(ExportFormat.IMAGE)
        vm.onPicked("tree")
        assertThat(vm.saved).isNotNull()
        assertThat(snapshot()).isEqualTo(before)
        assertThat(store.get(created.id)).isEqualTo(d)
    }

    // ------------------------------------------------------------ several formats at once

    private fun many(n: Int = 2, vararg f: ExportFormat) = vm(doc(n)).also { it.formats = f.toSet() }

    @Test fun twoFormatsBuildBothFiles() {
        val vm = many(2, ExportFormat.IMAGE, ExportFormat.PDF, ExportFormat.WORD) // the order chosen does not matter
        assertThat(vm.needsFolder).isTrue()
        val seen = mutableListOf<ExportProgress>()
        vm.share()
        val files = vm.shareRequest!!.files
        assertThat(files.map { it.name }).containsExactly("Lease.pdf", "Lease.docx", "Lease 1.jpg", "Lease 2.jpg")
        assertThat(files.all { it.isFile && it.parentFile.parentFile == sessions }).isTrue() // one session folder
        assertThat(source.imageCalls).isEqualTo(2); assertThat(source.wordCalls).isEqualTo(2)
        val req = ExportRequest("d", "Lease", setOf(ExportFormat.PDF, ExportFormat.IMAGE))
        kotlinx.coroutines.runBlocking { runner().build(req, doc(1).pages, "Lease", false) { seen += it } }
        assertThat(seen.map { it.file to it.files }.distinct()).containsExactly(1 to 2, 2 to 2)
        assertThat(many(1, ExportFormat.PDF, ExportFormat.IMAGE).needsFolder).isTrue() // two files, even for one page
        assertThat(many(1, ExportFormat.IMAGE).needsFolder).isFalse()
    }

    @Test fun lastFormatStaysOn() {
        val vm = vm()
        assertThat(vm.formats).containsExactly(ExportFormat.PDF)
        vm.toggle(ExportFormat.PDF)
        assertThat(vm.formats).containsExactly(ExportFormat.PDF)
        vm.toggle(ExportFormat.WORD); vm.toggle(ExportFormat.PDF)
        assertThat(vm.formats).containsExactly(ExportFormat.WORD)
        vm.toggle(ExportFormat.WORD)
        assertThat(vm.formats).containsExactly(ExportFormat.WORD)
    }

    @Test fun cancelDeletesEveryFormat() {
        val vm = many(2, ExportFormat.PDF, ExportFormat.IMAGE)
        source.onRender = { if (it == 3) vm.cancel() } // two PDF pages, then the first image
        vm.onPicked("tree")
        assertThat(source.imageCalls).isEqualTo(1)
        assertThat(vm.saved).isNull(); assertThat(vm.error).isNull(); assertThat(vm.progress).isNull()
        assertThat(sessionFiles()).isEmpty(); assertThat(sessions.listFiles()!!.filter { it.exists() }).isEmpty()
        assertThat(docs.created).isEmpty()
        // cancelled while copying: the files already created in the folder are removed too
        val saving = many(2, ExportFormat.PDF, ExportFormat.IMAGE); source.onRender = {}
        docs.onWrite = { saving.cancel() }
        saving.onPicked("tree")
        assertThat(docs.created).isNotEmpty(); assertThat(docs.deleted).containsAll(docs.created); assertThat(docs.data).isEmpty()
        assertThat(sessionFiles()).isEmpty()
    }

    @Test fun multiFormatNeverOverwrites() {
        val vm = many(2, ExportFormat.PDF, ExportFormat.WORD, ExportFormat.IMAGE)
        docs.existing = setOf("Lease.pdf", "Lease 1.jpg", "Lease 1 (2).jpg")
        vm.onPicked("tree")
        assertThat(docs.created).containsExactly("tree/Lease (2).pdf", "tree/Lease.docx", "tree/Lease 1 (3).jpg", "tree/Lease 2.jpg")
        assertThat(vm.saved!!.files.map { it.name }).containsExactly("Lease (2).pdf", "Lease.docx", "Lease 1 (3).jpg", "Lease 2.jpg") // what was written, not what was planned
        vm.shareSaved(); assertThat(vm.shareRequest!!.files.map { it.name }).containsExactly("Lease.pdf", "Lease.docx", "Lease 1.jpg", "Lease 2.jpg")
        assertThat(freeNames(listOf("a.pdf", "a.pdf")) { false }).containsExactly("a.pdf", "a (2).pdf")
    }

    @Test fun ocrQuestionOnceForSeveralFormats() {
        val vm = many(3, ExportFormat.PDF, ExportFormat.WORD)
        source.failOcrOn = setOf("p2")
        vm.onPicked("tree")
        assertThat(vm.askMissing).isEqualTo(1)
        assertThat(source.wordCalls).isEqualTo(0); assertThat(docs.created).isEmpty(); assertThat(sessionFiles()).isEmpty() // nothing written yet
        vm.continueWithoutText()
        assertThat(vm.askMissing).isNull(); assertThat(vm.error).isNull()
        assertThat(vm.saved!!.files.map { it.name }).containsExactly("Lease.pdf", "Lease.docx")
        assertThat(docs.created).containsExactly("tree/Lease.pdf", "tree/Lease.docx")
    }

    @Test fun mixedShareUsesWildcardMime() {
        val vm = many(2, ExportFormat.PDF, ExportFormat.IMAGE)
        vm.share()
        assertThat(vm.shareRequest!!.mime).isEqualTo("*/*")
        vm.shareHandled(); vm.formats = setOf(ExportFormat.IMAGE); vm.share()
        assertThat(vm.shareRequest!!.mime).isEqualTo("image/jpeg") // the common one
        vm.shareHandled(); vm.formats = setOf(ExportFormat.PDF, ExportFormat.WORD); vm.onPicked("tree"); vm.shareSaved()
        assertThat(vm.shareRequest!!.mime).isEqualTo("*/*")
        assertThat(vm.shareRequest!!.files).hasSize(2)
    }

    @Test fun resetGoesBackToPdfOnly() {
        val vm = many(2, ExportFormat.WORD, ExportFormat.IMAGE)
        vm.reset()
        assertThat(vm.formats).containsExactly(ExportFormat.PDF)
        assertThat(makesNames(setOf(ExportFormat.PDF, ExportFormat.IMAGE), "Receipt", 2)).isEqualTo("Receipt.pdf · Receipt 1.jpg…")
        assertThat(makesNames(setOf(ExportFormat.WORD, ExportFormat.PDF), "Receipt", 1)).isEqualTo("Receipt.pdf · Receipt.docx")
    }
}
