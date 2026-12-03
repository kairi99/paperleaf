// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.PlacedSignature
import io.github.kairi99.scanner.storage.StoredDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class SignatureStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ids = AtomicLong()
    private val time = AtomicLong(1_000)
    private fun sigs() = SignatureStore(File(tmp.root, "signatures"), { time.incrementAndGet() }, newId = { UUID(0, 100 + ids.incrementAndGet()) })
    private fun docs() = DocumentStore(tmp.root, { time.incrementAndGet() }, newId = { UUID(0, 100 + ids.incrementAndGet()) })
    private val line = listOf(SignatureStroke(listOf(0.1, 0.5, 0.3, 0.4, 0.6, 0.6)), SignatureStroke(listOf(0.7, 0.2, 0.9, 0.3)))
    private val quad = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)

    private fun docWithSignature(d: DocumentStore, sigId: String, pages: Int): StoredDocument {
        var doc = d.create("A")
        repeat(pages) { doc = d.addPage(doc.id, { it.writeText("jpeg") }, quad) }
        return doc.pages.fold(doc) { _, p -> d.updatePage(doc.id, p.id) { it.copy(signatures = listOf(PlacedSignature(sigId, listOf(0.1, 0.1, 0.5, 0.3)))) } }
    }

    @Test fun strokesRoundTrip() {
        val saved = sigs().save(Ink.BLUE, 2.5, line)
        val back = sigs().list().single()
        assertThat(back).isEqualTo(saved)
        assertThat(back.strokes).isEqualTo(line)
        assertThat(back.ink).isEqualTo(Ink.BLUE)
        assertThat(back.aspect).isEqualTo(2.5)
        assertThat(File(tmp.root, "signatures").list()!!.toList()).containsExactly("${saved.id}.json")
    }

    @Test fun atMostThreeSignatures() {
        val s = sigs()
        repeat(3) { s.save(Ink.BLACK, 2.0, line) }
        assertThatThrownBy { s.save(Ink.BLACK, 2.0, line) }.isInstanceOf(TooManySignatures::class.java)
        assertThat(s.list()).hasSize(3)
    }

    @Test fun emptyPadCannotSave() {
        assertThat(canSaveSignature(emptyList(), 1.0)).isFalse()
        assertThat(canSaveSignature(listOf(SignatureStroke(listOf(0.5, 0.5))), 1.0)).isFalse() // a dot
        assertThat(canSaveSignature(listOf(SignatureStroke(listOf(0.5, 0.5, 0.51, 0.5))), 1.0)).isFalse() // shorter than MIN_STROKE_LENGTH
        assertThat(canSaveSignature(line, 1.0)).isTrue()
        assertThatThrownBy { sigs().save(Ink.BLACK, 2.0, emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test fun strokeLengthUsesPadWidth() {
        val up = SignatureStroke(listOf(0.5, 0.0, 0.5, 1.0)) // the full pad height
        assertThat(strokeLength(up, 1.0)).isEqualTo(1.0)
        assertThat(strokeLength(up, 2.0)).isEqualTo(0.5) // a pad twice as wide as tall: height is half a width
        val across = SignatureStroke(listOf(0.0, 0.5, 1.0, 0.5))
        assertThat(strokeLength(across, 4.0)).isEqualTo(1.0)
        assertThat(canSaveSignature(listOf(SignatureStroke(listOf(0.5, 0.5, 0.5, 0.58))), 4.0)).isFalse() // 0.02 of the width
    }

    @Test fun corruptSignatureIgnoredNotCrash() {
        val s = sigs()
        val good = s.save(Ink.BLACK, 2.0, line)
        File(tmp.root, "signatures/garbage.json").writeText("{not json")
        File(tmp.root, "signatures/${UUID(0, 5)}.json").writeBytes(byteArrayOf(0, -1, 7))
        File(tmp.root, "signatures/${UUID(0, 6)}.json").writeText("""{"id":"${UUID(0, 6)}","createdAt":1,"ink":"BLACK","aspect":2.0,"strokes":[{"points":[0.1,2.0]}]}""")
        assertThat(s.list()).containsExactly(good)
    }

    @Test fun deletingUsedSignatureAsksFirst() {
        val s = sigs(); val d = docs()
        val sig = s.save(Ink.BLACK, 2.0, line)
        val other = s.save(Ink.BLUE, 2.0, line)
        val doc = docWithSignature(d, sig.id, 2)
        val keep = d.create("B").let { b -> d.addPage(b.id, { it.writeText("jpeg") }, quad) }
        d.updatePage(keep.id, keep.pages.single().id) { it.copy(signatures = listOf(PlacedSignature(other.id, listOf(0.1, 0.1, 0.5, 0.3)))) }
        val vm = SignaturesViewModel(s, d, CoroutineScope(Dispatchers.Unconfined))
        vm.reload()
        vm.requestDelete(sig.id)
        assertThat(vm.askRemoveFrom).isEqualTo(2) // asked first: nothing deleted yet
        assertThat(s.list()).hasSize(2)
        assertThat(d.get(doc.id).pages.all { it.signatures.isNotEmpty() }).isTrue()
        vm.confirmDelete()
        assertThat(vm.askRemoveFrom).isNull()
        assertThat(s.list()).containsExactly(other)
        assertThat(d.get(doc.id).pages.all { it.signatures.isEmpty() }).isTrue()
        assertThat(d.get(keep.id).pages.single().signatures.single().sigId).isEqualTo(other.id) // other pages untouched
        vm.requestDelete(other.id) // used by one page: asks again
        assertThat(vm.askRemoveFrom).isEqualTo(1)
        vm.dismissDelete()
        assertThat(s.list()).hasSize(1)
    }

    @Test fun unusedSignatureDeletesWithoutAsking() {
        val s = sigs(); val sig = s.save(Ink.BLACK, 2.0, line)
        val vm = SignaturesViewModel(s, docs(), CoroutineScope(Dispatchers.Unconfined))
        vm.requestDelete(sig.id)
        assertThat(vm.askRemoveFrom).isNull()
        assertThat(s.list()).isEmpty()
    }

    @Test fun oldPageJsonWithoutSignaturesStillLoads() {
        val d = docs()
        val doc = d.create("A").let { d.addPage(it.id, { f -> f.writeText("jpeg") }, quad) }
        val f = File(tmp.root, "documents/${doc.id}/document.json")
        f.writeText(f.readText().replace(Regex(",\"signatures\":\\[[^\\]]*\\]"), "").also { assertThat(it).doesNotContain("signatures") })
        assertThat(docs().get(doc.id).pages.single().signatures).isEmpty()
    }
}
