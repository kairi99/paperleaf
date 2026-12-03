// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import io.github.kairi99.scanner.imaging.filters.PageFilter
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Test file layer: runs the real steps, but fails one chosen step (by step name and file-name suffix). */
private class FaultyFiles(private val real: FileOps = RealFileOps) : FileOps by real {
    var failStep: String? = null
    var failWith: IOException = IOException("injected")
    private fun maybeFail(step: String, file: File, suffix: String) {
        if (failStep == step && file.name.endsWith(suffix)) throw failWith
    }
    override fun writePhoto(tmp: File, body: (File) -> Unit) {
        maybeFail("writePhoto", tmp, ".jpg.tmp"); real.writePhoto(tmp, body)
    }
    override fun writeBytes(tmp: File, bytes: ByteArray) {
        maybeFail("writeJson", tmp, "document.json.tmp"); real.writeBytes(tmp, bytes)
    }
    override fun sync(file: File) {
        maybeFail("syncPhoto", file, ".jpg.tmp"); maybeFail("syncJson", file, "document.json.tmp"); real.sync(file)
    }
    override fun move(from: File, to: File) {
        maybeFail("movePhoto", to, ".jpg"); maybeFail("moveJson", to, "document.json"); real.move(from, to)
    }
}

class DocumentStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ids = AtomicLong()
    private val time = AtomicLong(1_000)
    private val files = FaultyFiles()

    private fun store(f: FileOps = files) =
        DocumentStore(tmp.root, { time.incrementAndGet() }, f, { UUID(0, ids.incrementAndGet()) })

    private fun photo(text: String = "jpeg-bytes"): (File) -> Unit = { it.writeText(text) }
    private fun ok(e: DocumentEntry) = (e as DocumentEntry.Ok).doc
    private fun docDir(doc: StoredDocument) = File(tmp.root, "documents/${doc.id}")
    private fun snapshot(dir: File) = dir.walkTopDown().filter { it.isFile }.sortedBy { it.name }
        .map { it.name to it.readBytes().toList() }.toList()

    @Test fun createdDocumentReopensWithZeroPages() {
        val doc = store().create("Receipts")
        val back = ok(store().list().single())
        assertThat(back).isEqualTo(doc)
        assertThat(back.pages).isEmpty()
        assertThat(File(docDir(doc), "document.json").readText()).contains("\"formatVersion\":1")
    }

    @Test fun pageSurvivesReopen() {
        val s = store()
        val doc = s.create("A")
        s.addPage(doc.id, photo("one"), null)
        val two = s.addPage(doc.id, photo("two"), listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0))
        val back = ok(store().list().single())
        assertThat(back.pages).hasSize(2)
        assertThat(back).isEqualTo(two)
        assertThat(File(docDir(doc), back.pages[1].photo).readText()).isEqualTo("two")
    }

    @Test fun pageOrderIsKeptAfterThreeAdditions() {
        val s = store()
        val doc = s.create("A")
        val added = (1..3).map { s.addPage(doc.id, photo("p$it"), null).pages.last().id }
        assertThat(ok(store().list().single()).pages.map { it.id }).isEqualTo(added)
    }

    @Test fun readingAgainChangesNothing() {
        val s = store()
        val doc = s.create("A")
        s.addPage(doc.id, photo(), null)
        val before = snapshot(docDir(doc))
        store().list(); store().list()
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
    }

    @Test fun interruptedSaveKeepsLastCompleteVersion() {
        for (step in listOf("writePhoto", "syncPhoto", "movePhoto", "writeJson", "syncJson", "moveJson")) {
            val local = TemporaryFolder().also { it.create() }
            val f = FaultyFiles()
            val n = AtomicLong()
            fun mk() = DocumentStore(local.root, { 5 }, f, { UUID(0, n.incrementAndGet()) })
            val s = mk()
            val doc = s.create("A")
            val good = s.addPage(doc.id, photo("good"), null)
            val jsonBefore = File(local.root, "documents/${doc.id}/document.json").readBytes()
            f.failStep = step
            assertThatThrownBy { s.addPage(doc.id, photo("bad"), null) }
                .describedAs(step).isInstanceOf(StorageException.WriteFailed::class.java)
            f.failStep = null
            assertThat(mk().list().map { (it as DocumentEntry.Ok).doc }).describedAs(step).containsExactly(good)
            assertThat(File(local.root, "documents/${doc.id}/document.json").readBytes()).describedAs(step).isEqualTo(jsonBefore)
            val leftovers = File(local.root, "documents/${doc.id}").list()!!.filter { it.endsWith(".tmp") }
            assertThat(leftovers).describedAs(step).isEmpty()
            // After moveJson fails, the finished photo stays: it is not listed, and is never deleted automatically.
            if (step == "moveJson") assertThat(File(local.root, "documents/${doc.id}").list()!!.count { it.endsWith(".jpg") }).isEqualTo(2)
            // The store still works afterwards.
            assertThat(mk().addPage(doc.id, photo("again"), null).pages).hasSize(2)
            local.delete()
        }
    }

    @Test fun failedCreateLeavesNoFolder() {
        files.failStep = "moveJson"
        assertThatThrownBy { store().create("A") }.isInstanceOf(StorageException.WriteFailed::class.java)
        assertThat(store().list()).isEmpty()
        assertThat(File(tmp.root, "documents").list()!!).isEmpty()
    }

    @Test fun damagedJsonIsShownNotDeleted() {
        val s = store()
        val bad = s.create("Bad")
        val good = s.create("Good")
        File(docDir(bad), "document.json").writeText("{")
        val list = store().list()
        assertThat(list[0]).isEqualTo(DocumentEntry.Ok(good))
        assertThat((list[1] as DocumentEntry.Damaged).folder).isEqualTo(bad.id)
        assertThat(docDir(bad)).exists()
        assertThat(File(docDir(bad), "document.json").readText()).isEqualTo("{")
    }

    @Test fun diskFullKeepsExistingPages() {
        val s = store()
        val doc = s.create("A")
        val one = s.addPage(doc.id, photo("one"), null)
        files.failStep = "writePhoto"
        files.failWith = IOException("write failed: ENOSPC (No space left on device)")
        assertThatThrownBy { s.addPage(doc.id, photo("two"), null) }.isInstanceOf(StorageException.NoSpace::class.java)
        files.failStep = null
        assertThat(ok(store().list().single())).isEqualTo(one)
    }

    @Test fun photoCallbackDiskFullIsNoSpace() {
        val s = store()
        val doc = s.create("A")
        assertThatThrownBy { s.addPage(doc.id, { throw IOException("No space left on device") }, null) }
            .isInstanceOf(StorageException.NoSpace::class.java)
        assertThat(docDir(doc).list()!!.toList()).containsExactly("document.json")
    }

    @Test fun newestFirst() {
        val s = store()
        val a = s.create("a"); val b = s.create("b"); val c = s.create("c")
        assertThat(store().list().map { ok(it).id }).containsExactly(c.id, b.id, a.id)
    }

    @Test fun equalTimesSortById() {
        val s = DocumentStore(tmp.root, { 7 }, files, { UUID(0, ids.incrementAndGet()) })
        val a = s.create("same"); val b = s.create("same")
        assertThat(store().list().map { ok(it).id }).containsExactly(a.id, b.id)
        assertThat(a.name).isEqualTo(b.name)
    }

    @Test fun unknownFormatVersionIsDamaged() {
        val doc = store().create("A")
        File(docDir(doc), "document.json").writeText("""{"formatVersion":2,"id":"${doc.id}","name":"A","createdAt":1,"pages":[]}""")
        val d = store().list().single() as DocumentEntry.Damaged
        assertThat(d.reason).contains("format version 2")
    }

    private fun damagedAfter(edit: (String, String) -> String): DocumentEntry {
        val s = store()
        val doc = s.create("A")
        val page = s.addPage(doc.id, photo(), null).pages.single()
        val json = File(docDir(doc), "document.json")
        json.writeText(edit(json.readText(), page.photo))
        return store().list().single()
    }

    @Test fun badContentIsDamaged() {
        val cases = mapOf<String, (String, String) -> String>(
            "unknown field" to { j, _ -> j.replaceFirst("{", "{\"extra\":1,") },
            "bad rotation" to { j, _ -> j.replace("\"rotation\":0", "\"rotation\":45") },
            "short corners" to { j, _ -> j.replace("\"corners\":null", "\"corners\":[0.1,0.2]") },
            "corner above 1" to { j, _ -> j.replace("\"corners\":null", "\"corners\":[0,0,2,0,1,1,0,1]") },
            "negative corner" to { j, _ -> j.replace("\"corners\":null", "\"corners\":[-0.5,0,1,0,1,1,0,1]") },
            "path in photo" to { j, p -> j.replace(p, "../$p") },
            "subfolder photo" to { j, p -> j.replace(p, "sub/$p") },
            "non uuid photo" to { j, _ -> j.replace(Regex("page-[0-9a-f-]+\\.jpg"), "photo.jpg") },
            "missing photo file" to { j, _ -> j },
            "not an object" to { _, _ -> "[]" },
        )
        for ((name, edit) in cases) {
            val dir = TemporaryFolder().also { it.create() }
            val n = AtomicLong()
            val s = DocumentStore(dir.root, { 1 }, files, { UUID(0, n.incrementAndGet()) })
            val doc = s.create("A")
            val page = s.addPage(doc.id, photo(), null).pages.single()
            val json = File(dir.root, "documents/${doc.id}/document.json")
            json.writeText(edit(json.readText(), page.photo))
            if (name == "missing photo file") File(dir.root, "documents/${doc.id}/${page.photo}").delete()
            val entry = DocumentStore(dir.root, { 1 }).list().single()
            assertThat(entry).describedAs(name).isInstanceOf(DocumentEntry.Damaged::class.java)
            dir.delete()
        }
    }

    @Test fun emptyPhotoFileIsDamaged() {
        val s = store()
        val doc = s.create("A")
        val page = s.addPage(doc.id, photo(), null).pages.single()
        File(docDir(doc), page.photo).writeBytes(ByteArray(0))
        assertThat(store().list().single()).isInstanceOf(DocumentEntry.Damaged::class.java)
    }

    @Test fun foldersThatAreNotUuidsAreIgnored() {
        val s = store()
        val doc = s.create("A")
        File(tmp.root, "documents/not-a-uuid").mkdirs()
        File(tmp.root, "documents/..x").mkdirs()
        File(tmp.root, "documents/${UUID(0xabc, 0xdef).toString().uppercase()}").mkdirs()
        File(tmp.root, "documents/stray.txt").writeText("x")
        assertThat(store().list().map { ok(it).id }).containsExactly(doc.id)
    }

    @Test fun folderIdMustMatchDocumentId() {
        val doc = store().create("A")
        val other = File(tmp.root, "documents/${UUID(8, 8)}")
        docDir(doc).renameTo(other)
        assertThat(store().list().single()).isInstanceOf(DocumentEntry.Damaged::class.java)
    }

    @Test fun listIgnoresTempFilesAndLeftoverPhotosAndChangesNothing() {
        val s = store()
        val doc = s.create("A")
        s.addPage(doc.id, photo(), null)
        File(docDir(doc), "document.json.tmp").writeText("{")
        File(docDir(doc), "page-${UUID(5, 5)}.jpg.tmp").writeText("partial")
        File(docDir(doc), "page-${UUID(6, 6)}.jpg").writeText("orphan")
        val before = snapshot(docDir(doc))
        assertThat(ok(store().list().single()).pages).hasSize(1)
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
    }

    @Test fun addPageToUnknownOrDamagedDocumentThrowsAndWritesNothing() {
        val s = store()
        assertThatThrownBy { s.addPage(UUID(3, 3).toString(), photo(), null) }.isInstanceOf(StorageException.NotFound::class.java)
        assertThatThrownBy { s.addPage("../evil", photo(), null) }.isInstanceOf(StorageException.NotFound::class.java)
        val doc = s.create("A")
        File(docDir(doc), "document.json").writeText("{")
        val before = snapshot(docDir(doc))
        var called = false
        assertThatThrownBy { s.addPage(doc.id, { called = true }, null) }.isInstanceOf(StorageException.Damaged::class.java)
        assertThat(called).isFalse()
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
        assertThat(File(tmp.root, "documents").list()!!.toList()).containsExactly(doc.id)
    }

    @Test fun addPageRejectsBadCornersWithoutWriting() {
        val s = store()
        val doc = s.create("A")
        val before = snapshot(docDir(doc))
        assertThatThrownBy { s.addPage(doc.id, photo(), listOf(0.0, 1.0)) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { s.addPage(doc.id, photo(), List(8) { Double.NaN }) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
    }

    @Test fun namesAreTrimmedLimitedAndFreeText() {
        val s = store()
        assertThat(s.create("  Tax 2026  ").name).isEqualTo("Tax 2026")
        assertThat(s.create("x".repeat(300)).name).hasSize(120)
        assertThat(s.create("😀".repeat(200)).name.let { it.codePointCount(0, it.length) }).isEqualTo(120)
        assertThat(s.create("Factura ñ \"quoted\" / ../ 日本語").name).isEqualTo("Factura ñ \"quoted\" / ../ 日本語")
        val spanish = DocumentStore(tmp.root, { 0 }, files, { UUID(0, ids.incrementAndGet()) }) {
            defaultDocumentName(it, Locale.forLanguageTag("es"), ZoneId.of("UTC"))
        }
        assertThat(spanish.create("   ").name).isEqualTo("Escaneo 1 ene 1970")
        assertThat(store().list()).hasSize(5)
        assertThat(File(tmp.root, "documents").list()!!.all { runCatching { UUID.fromString(it) }.isSuccess }).isTrue()
    }

    @Test fun twoThreadsAddingPagesKeepBoth() {
        val s = store()
        val doc = s.create("A")
        val go = CountDownLatch(1)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val ts = (1..2).map { t ->
            thread {
                try { go.await(); repeat(5) { s.addPage(doc.id, photo("t$t"), null) } } catch (e: Throwable) { errors.add(e) }
            }
        }
        go.countDown(); ts.forEach { it.join() }
        assertThat(errors).isEmpty()
        assertThat(ok(store().list().single()).pages).hasSize(10)
    }

    @Test fun defaultNamesInBothLanguages() {
        val utc = ZoneId.of("UTC")
        val t = 1_796_083_200_000L + 3_600_000 // 2026-12-01 01:00 UTC
        assertThat(defaultDocumentName(t, Locale.ENGLISH, utc)).isEqualTo("Scan 1 Dec 2026")
        assertThat(defaultDocumentName(t, Locale.forLanguageTag("es-EC"), utc)).isEqualTo("Escaneo 1 dic 2026")
        assertThat(defaultDocumentName(t, Locale.FRANCE, utc)).isEqualTo("Scan 1 Dec 2026")
    }

    @Test fun defaultNameUsesTheGivenZoneAroundMidnight() {
        val t = 1_796_083_200_000L - 60_000 // 2026-11-30 23:59 UTC
        assertThat(defaultDocumentName(t, Locale.ENGLISH, ZoneId.of("UTC"))).isEqualTo("Scan 30 Nov 2026")
        assertThat(defaultDocumentName(t, Locale.ENGLISH, ZoneId.of("Asia/Tokyo"))).isEqualTo("Scan 1 Dec 2026")
        assertThat(defaultDocumentName(t, Locale.ENGLISH, ZoneId.of("America/Guayaquil"))).isEqualTo("Scan 30 Nov 2026")
        assertThat(defaultDocumentName(t, Locale.forLanguageTag("es"), ZoneId.of("Pacific/Kiritimati"))).isEqualTo("Escaneo 1 dic 2026")
    }

    @Test fun everyMonthAbbreviationIsFixed() {
        val en = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val es = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
        for (m in 1..12) {
            val t = java.time.LocalDate.of(2026, m, 15).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
            assertThat(defaultDocumentName(t, Locale.ENGLISH, ZoneId.of("UTC"))).isEqualTo("Scan 15 ${en[m - 1]} 2026")
            assertThat(defaultDocumentName(t, Locale("es"), ZoneId.of("UTC"))).isEqualTo("Escaneo 15 ${es[m - 1]} 2026")
        }
    }

    // ---- edits ----

    private val tenMin = 10 * 60 * 1000L
    private fun twoPages(s: DocumentStore): StoredDocument {
        val doc = s.create("A")
        s.addPage(doc.id, photo("one"), null)
        return s.addPage(doc.id, photo("two"), null)
    }
    private fun jpgs(doc: StoredDocument) = docDir(doc).list()!!.filter { it.endsWith(".jpg") }.sorted()

    @Test fun stage1JsonStillLoads() {
        val doc = store().create("A")
        val photo = "page-${UUID(9, 9)}.jpg"
        File(docDir(doc), photo).writeText("x")
        File(docDir(doc), "document.json").writeText(
            """{"formatVersion":1,"id":"${doc.id}","name":"A","createdAt":1,"pages":[{"id":"${UUID(7, 7)}","photo":"$photo","corners":null,"rotation":90}]}"""
        )
        val page = ok(store().list().single()).pages.single()
        assertThat(page.filter).isEqualTo(PageFilter.ENHANCE)
        assertThat(page.idCard).isFalse()
        assertThat(page.back).isNull()
        assertThat(page.rotation).isEqualTo(90)
    }

    @Test fun renameTrimsAndRejectsEmpty() {
        val s = store()
        val doc = s.create("A")
        assertThat(s.rename(doc.id, "  Tax  ").name).isEqualTo("Tax")
        assertThat(ok(store().list().single()).name).isEqualTo("Tax")
        val before = snapshot(docDir(doc))
        assertThatThrownBy { s.rename(doc.id, "   ") }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
    }

    @Test fun movePageKeepsAllPages() {
        val s = store()
        val doc = s.create("A")
        val ids = (1..3).map { s.addPage(doc.id, photo("p$it"), null).pages.last().id }
        assertThat(s.movePage(doc.id, ids[0], 2).pages.map { it.id }).containsExactly(ids[1], ids[2], ids[0])
        assertThat(s.movePage(doc.id, ids[0], 99).pages.map { it.id }).containsExactly(ids[1], ids[2], ids[0]) // clamped, same place
        assertThat(s.movePage(doc.id, ids[0], -5).pages.map { it.id }).containsExactly(ids[0], ids[1], ids[2])
        assertThat(ok(store().list().single()).pages.map { it.id }).containsExactly(ids[0], ids[1], ids[2])
    }

    @Test fun movePageToOwnPositionWritesNothing() {
        val s = store()
        val doc = twoPages(s)
        val before = snapshot(docDir(doc))
        val f = FaultyFiles().also { it.failStep = "writeJson" }
        assertThat(store(f).movePage(doc.id, doc.pages[1].id, 1)).isEqualTo(doc)
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
    }

    @Test fun deletePageRemovesPhotoAfterJson() {
        val s = store()
        val doc = twoPages(s)
        val gone = doc.pages[0]
        // JSON write fails: both photos stay and the JSON is unchanged.
        files.failStep = "moveJson"
        assertThatThrownBy { s.deletePage(doc.id, gone.id) }.isInstanceOf(StorageException.WriteFailed::class.java)
        files.failStep = null
        assertThat(jpgs(doc)).hasSize(2)
        assertThat(ok(store().list().single())).isEqualTo(doc)
        // Success: page and photo are gone.
        val after = s.deletePage(doc.id, gone.id)
        assertThat(after.pages).containsExactly(doc.pages[1])
        assertThat(jpgs(doc)).containsExactly(doc.pages[1].photo)
        assertThat(docDir(doc).list()!!.filter { it.endsWith(".tmp") }).isEmpty()
    }

    @Test fun deleteLastPageKeepsEmptyDocument() {
        val s = store()
        val doc = s.create("A")
        val one = s.addPage(doc.id, photo(), null)
        val after = s.deletePage(doc.id, one.pages.single().id)
        assertThat(after.pages).isEmpty()
        assertThat(ok(store().list().single()).pages).isEmpty()
        assertThat(jpgs(doc)).isEmpty()
    }

    @Test fun deletePageFailureToDeletePhotoStillSucceeds() {
        val s = store()
        val doc = twoPages(s)
        val flaky = object : FileOps by RealFileOps {
            override fun delete(file: File) { if (file.name.endsWith(".jpg")) throw IOException("injected") else RealFileOps.delete(file) }
        }
        val after = store(flaky).deletePage(doc.id, doc.pages[0].id)
        assertThat(after.pages).hasSize(1)
        assertThat(jpgs(doc)).hasSize(2) // left for the orphan clean-up
    }

    @Test fun replacePhotoKeepsPlaceAndFilter() {
        val s = store()
        val doc = twoPages(s)
        val first = doc.pages[0]
        s.updatePage(doc.id, first.id) { it.copy(filter = PageFilter.BW, rotation = 90) }
        val after = s.replacePhoto(doc.id, first.id, CardSide.FRONT, photo("new"), listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9))
        val page = after.pages[0]
        assertThat(page.id).isEqualTo(first.id)
        assertThat(page.filter).isEqualTo(PageFilter.BW)
        assertThat(page.rotation).isEqualTo(0)
        assertThat(page.photo).isNotEqualTo(first.photo)
        assertThat(page.corners).isNotNull()
        assertThat(File(docDir(doc), page.photo).readText()).isEqualTo("new")
        assertThat(File(docDir(doc), first.photo)).doesNotExist()
        assertThat(ok(store().list().single())).isEqualTo(after)
    }

    @Test fun replacePhotoSetsDetectedCorners() {
        val s = store()
        val doc = twoPages(s)
        val c = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
        assertThat(s.replacePhoto(doc.id, doc.pages[0].id, CardSide.FRONT, photo("new"), c).pages[0].detectedCorners).isEqualTo(c)
    }

    @Test fun replacePhotoFailureKeepsOldPhoto() {
        for (step in listOf("writePhoto", "syncPhoto", "movePhoto", "writeJson", "syncJson", "moveJson")) {
            val s = store()
            val doc = twoPages(s)
            val old = File(docDir(doc), doc.pages[0].photo).readBytes()
            val jsonBefore = File(docDir(doc), "document.json").readBytes()
            files.failStep = step
            assertThatThrownBy { s.replacePhoto(doc.id, doc.pages[0].id, CardSide.FRONT, photo("new"), null) }
                .describedAs(step).isInstanceOf(StorageException.WriteFailed::class.java)
            files.failStep = null
            assertThat(File(docDir(doc), doc.pages[0].photo).readBytes()).describedAs(step).isEqualTo(old)
            assertThat(File(docDir(doc), "document.json").readBytes()).describedAs(step).isEqualTo(jsonBefore)
            assertThat(docDir(doc).list()!!.filter { it.endsWith(".tmp") }).describedAs(step).isEmpty()
            assertThat(ok(store().list().first { ok(it).id == doc.id })).isEqualTo(doc)
        }
    }

    @Test fun cardBackIsAddedReplacedAndDeletedWithItsPage() {
        val s = store()
        val doc = s.create("ID")
        val page = s.addPage(doc.id, photo("front"), null).pages.single()
        assertThatThrownBy { s.addCardBack(doc.id, page.id, photo("b"), null) }.isInstanceOf(IllegalArgumentException::class.java)
        s.updatePage(doc.id, page.id) { it.copy(idCard = true) }
        val withBack = s.addCardBack(doc.id, page.id, photo("back"), null).pages.single()
        assertThat(File(docDir(doc), withBack.back!!.photo).readText()).isEqualTo("back")
        assertThatThrownBy { s.addCardBack(doc.id, page.id, photo("b2"), null) }.isInstanceOf(IllegalArgumentException::class.java)
        val replaced = s.replacePhoto(doc.id, page.id, CardSide.BACK, photo("back2"), null).pages.single()
        assertThat(replaced.back!!.photo).isNotEqualTo(withBack.back!!.photo)
        assertThat(replaced.photo).isEqualTo(withBack.photo)
        assertThat(jpgs(doc)).hasSize(2)
        assertThat(ok(store().list().single()).pages.single()).isEqualTo(replaced)
        s.deletePage(doc.id, page.id)
        assertThat(jpgs(doc)).isEmpty()
    }

    @Test fun updatePagesWritesOnce() {
        val s = store()
        val doc = twoPages(s)
        var jsonMoves = 0
        val counting = object : FileOps by files {
            override fun move(from: File, to: File) { if (to.name == "document.json") jsonMoves++; files.move(from, to) }
        }
        val after = store(counting).updatePages(doc.id) { it.copy(filter = PageFilter.ECO) }
        assertThat(jsonMoves).isEqualTo(1)
        assertThat(after.pages.map { it.filter }).containsOnly(PageFilter.ECO)
        assertThat(ok(store().list().single())).isEqualTo(after)
        store(counting).updatePages(doc.id) { it.copy(filter = PageFilter.ECO) } // nothing changes: nothing is written
        assertThat(jsonMoves).isEqualTo(1)
    }

    @Test fun updatePagesFailureChangesNothing() {
        val s = store()
        val doc = twoPages(s)
        val before = snapshot(docDir(doc))
        files.failStep = "moveJson"
        assertThatThrownBy { s.updatePages(doc.id) { it.copy(filter = PageFilter.BW) } }.isInstanceOf(StorageException.WriteFailed::class.java)
        files.failStep = null
        assertThatThrownBy { s.updatePages(doc.id) { it.copy(id = UUID(1, 1).toString()) } }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
        assertThat(ok(store().list().single())).isEqualTo(doc)
    }

    @Test fun updatePageRejectsNameChanges() {
        val s = store()
        val doc = s.create("ID")
        val page = s.addPage(doc.id, photo(), null).pages.single()
        s.updatePage(doc.id, page.id) { it.copy(idCard = true) }
        val withBack = s.addCardBack(doc.id, page.id, photo("b"), null).pages.single()
        val before = snapshot(docDir(doc))
        val other = "page-${UUID(4, 4)}.jpg"
        for (bad in listOf<(StoredPage) -> StoredPage>(
            { it.copy(id = UUID(1, 1).toString()) }, { it.copy(photo = other) },
            { it.copy(back = it.back!!.copy(photo = other)) }, { it.copy(back = null) },
            { it.copy(rotation = 45) }, { it.copy(corners = listOf(1.0)) }, { it.copy(idCard = false) },
        )) {
            assertThatThrownBy { s.updatePage(doc.id, withBack.id, bad) }.isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThat(snapshot(docDir(doc))).isEqualTo(before)
        assertThat(s.updatePage(doc.id, withBack.id) { it.copy(back = it.back!!.copy(rotation = 180)) }.pages.single().back!!.rotation).isEqualTo(180)
    }

    @Test fun badBackSideIsDamaged() {
        val s = store()
        val doc = s.create("ID")
        val page = s.addPage(doc.id, photo(), null).pages.single()
        s.updatePage(doc.id, page.id) { it.copy(idCard = true) }
        val withBack = s.addCardBack(doc.id, page.id, photo("b"), null).pages.single()
        val json = File(docDir(doc), "document.json")
        val good = json.readText()
        for ((name, edit) in mapOf<String, (String) -> String>(
            "not a card" to { it.replace("\"idCard\":true", "\"idCard\":false") },
            "bad photo name" to { it.replace(withBack.back!!.photo, "x.jpg") },
            "bad corners" to { it.replaceFirst(Regex("(\"back\":\\{[^}]*\"corners\":)null"), "$1[0.5]") },
            "bad rotation" to { it.replaceFirst(Regex("(\"back\":\\{[^}]*\"rotation\":)0"), "$1 7") },
        )) {
            json.writeText(edit(good))
            assertThat(store().list().single()).describedAs(name).isInstanceOf(DocumentEntry.Damaged::class.java)
        }
        json.writeText(good)
        File(docDir(doc), withBack.back!!.photo).delete()
        assertThat(store().list().single()).isInstanceOf(DocumentEntry.Damaged::class.java)
    }

    private fun orphanStore(now: Long) = DocumentStore(tmp.root, { now }, files, { UUID(0, ids.incrementAndGet()) })

    @Test fun orphanPhotoOlderThan10MinIsRemoved() {
        val now = 100 * tenMin
        val s = orphanStore(now)
        val doc = s.create("A")
        val page = s.addPage(doc.id, photo(), null).pages.single()
        val orphan = File(docDir(doc), "page-${UUID(6, 6)}.jpg").also { it.writeText("o"); it.setLastModified(now - tenMin - 1000) }
        val notPhoto = File(docDir(doc), "notes.txt").also { it.writeText("n"); it.setLastModified(0) }
        val tmpFile = File(docDir(doc), "page-${UUID(5, 5)}.jpg.tmp").also { it.writeText("t"); it.setLastModified(0) }
        File(docDir(doc), page.photo).setLastModified(0) // referenced: kept however old
        assertThat(ok(orphanStore(now).list().single()).pages).containsExactly(page)
        assertThat(orphan).doesNotExist()
        assertThat(notPhoto).exists()
        assertThat(tmpFile).exists()
        assertThat(File(docDir(doc), page.photo)).exists()
    }

    @Test fun recentOrphanIsKept() {
        val now = 100 * tenMin
        val s = orphanStore(now)
        val doc = s.create("A")
        val orphan = File(docDir(doc), "page-${UUID(6, 6)}.jpg").also { it.writeText("o"); it.setLastModified(now - tenMin + 1000) }
        orphanStore(now).list()
        assertThat(orphan).exists()
    }

    @Test fun orphansInDamagedDocumentAreKeptAndFailedCleanUpDoesNotFailList() {
        val now = 100 * tenMin
        val s = orphanStore(now)
        val bad = s.create("Bad")
        val good = s.create("Good")
        File(docDir(bad), "document.json").writeText("{")
        val old1 = File(docDir(bad), "page-${UUID(6, 6)}.jpg").also { it.writeText("o"); it.setLastModified(0) }
        val old2 = File(docDir(good), "page-${UUID(7, 7)}.jpg").also { it.writeText("o"); it.setLastModified(0) }
        val noDelete = object : FileOps by RealFileOps { override fun delete(file: File) { throw IOException("injected") } }
        val list = DocumentStore(tmp.root, { now }, noDelete).list()
        assertThat(list).hasSize(2)
        assertThat(old1).exists(); assertThat(old2).exists()
        DocumentStore(tmp.root, { now }).list()
        assertThat(old1).exists(); assertThat(old2).doesNotExist()
    }

    @Test fun deleteRemovesFolder() {
        val s = store()
        val doc = twoPages(s)
        val other = s.create("B")
        s.delete(doc.id)
        assertThat(docDir(doc)).doesNotExist()
        assertThat(File(tmp.root, "documents").list()!!.toList()).containsExactly(other.id)
        assertThatThrownBy { s.delete(doc.id) }.isInstanceOf(StorageException.NotFound::class.java)
        assertThatThrownBy { s.delete("../x") }.isInstanceOf(StorageException.NotFound::class.java)
    }

    @Test fun failedDeleteThrowsAndListFinishesIt() {
        val s = store()
        val doc = twoPages(s)
        val failing = object : FileOps by RealFileOps {
            override fun delete(file: File) { if (file.name.endsWith(".jpg")) throw IOException("injected") else RealFileOps.delete(file) }
        }
        assertThatThrownBy { store(failing).delete(doc.id) }.isInstanceOf(StorageException.WriteFailed::class.java)
        assertThat(store().list()).isEmpty() // hidden from the list at once
        assertThat(File(tmp.root, "documents").list()!!).isEmpty() // and finished
    }

    private val quad = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)

    @Test fun detectedCornersSavedOnAdd() {
        val s = store()
        val doc = s.create("A")
        val page = s.addPage(doc.id, photo("one"), quad).pages.single()
        assertThat(page.detectedCorners).isEqualTo(quad)
        assertThat(store().get(doc.id).pages.single().detectedCorners).isEqualTo(quad)
        val retaken = s.replacePhoto(doc.id, page.id, CardSide.FRONT, photo("two"), null).pages.single()
        assertThat(retaken.detectedCorners).isNull()
        s.updatePage(doc.id, page.id) { it.copy(idCard = true) }
        val withBack = s.addCardBack(doc.id, page.id, photo("back"), quad).pages.single()
        assertThat(withBack.back!!.detectedCorners).isEqualTo(quad)
        val newBack = s.replacePhoto(doc.id, page.id, CardSide.BACK, photo("back2"), quad).pages.single()
        assertThat(newBack.back!!.detectedCorners).isEqualTo(quad)
    }

    @Test fun updatePageCannotChangeDetectedCorners() {
        val s = store()
        val doc = s.create("A")
        val page = s.addPage(doc.id, photo("one"), quad).pages.single()
        assertThatThrownBy { s.updatePage(doc.id, page.id) { it.copy(detectedCorners = null) } }.isInstanceOf(IllegalArgumentException::class.java)
        s.updatePage(doc.id, page.id) { it.copy(idCard = true) }
        s.addCardBack(doc.id, page.id, photo("back"), quad)
        assertThatThrownBy { s.updatePage(doc.id, page.id) { it.copy(back = it.back!!.copy(detectedCorners = null)) } }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(s.updatePage(doc.id, page.id) { it.copy(corners = listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0)) }.pages.single().detectedCorners).isEqualTo(quad)
    }
}
