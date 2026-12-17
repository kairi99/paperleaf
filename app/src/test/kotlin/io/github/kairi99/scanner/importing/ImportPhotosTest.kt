// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.importing

import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class ImportPhotosTest {
    /** Fake store: the first save makes document "d" with pages p1, p2 ...; [calls] records the doc id each save got. */
    private class FakeSaver(val fail: Set<Int> = emptySet()) {
        val calls = mutableListOf<Pair<String?, String>>()
        var n = 0
        val save: suspend (String?, ByteArray) -> SavedPage? = { docId, bytes ->
            calls += docId to String(bytes)
            if (n++ in fail) null else SavedPage(docId ?: "d", "p${calls.size}")
        }
    }

    private fun run(items: List<String>, bad: Set<String> = emptySet(), saver: FakeSaver = FakeSaver(), progress: MutableList<Pair<Int, Int>> = mutableListOf()) =
        runBlocking {
            importPhotos(items, { if (it in bad) null else it.toByteArray() }, saver.save) { d, t -> progress += d to t }
        }

    @Test fun noEdgesFlagIsTrueWhenAnySavedPageHasNone() {
        var n = 0
        val r = runBlocking { importPhotos(listOf("a", "b"), { it.toByteArray() }, { d, _ -> n++; SavedPage(d ?: "d", "p$n", noEdges = n == 2) }) }
        assertThat(r.noEdges).isTrue()
    }

    @Test fun noEdgesFlagIsFalseWhenEveryPageHasEdges() {
        assertThat(run(listOf("a", "b")).noEdges).isFalse()
    }

    @Test fun sizeReadFromBoundsDecidesIfImageCanBeDecoded() {
        // Reading bounds never returns a bitmap, so only outWidth/outHeight may decide this.
        assertThat(importBoundsProblem(4000, 3000)).isNull()
        assertThat(importBoundsProblem(0, 3000)).isEqualTo("bad bounds")
        assertThat(importBoundsProblem(-1, -1)).isEqualTo("bad bounds")
        assertThat(importBoundsProblem(10001, 10000)).isEqualTo("too large")
        assertThat(importBoundsProblem(10000, 10000)).isNull()
    }

    @Test fun importSampleSizeCapsLongSide() {
        assertThat(importSampleSize(12000, 9000)).isEqualTo(4)
        assertThat(importSampleSize(3000, 4000)).isEqualTo(1)
        assertThat(importSampleSize(4001, 100)).isEqualTo(2)
    }

    @Test fun remainderScaledToMaxLongSide() {
        assertThat(importRemainderScale(4000, 3000)).isEqualTo(1f)
        val s = importRemainderScale(4500, 3000) // a decoder that gave 4500 instead of at most 4000
        assertThat(4500 * s).isLessThanOrEqualTo(4000f)
        assertThat(importRemainderScale(3000, 5000) * 5000).isLessThanOrEqualTo(4000f)
    }

    @Test fun transparentPngBecomesWhite() {
        val steps = mutableListOf<String>()
        drawOnWhite(Unit, { steps += "white" }, { steps += "photo" })
        assertThat(steps).containsExactly("white", "photo")
    }

    @Test fun hugeImageSkippedBeforeDecode() {
        assertThat(tooManyPixels(10_000, 10_000)).isFalse() // exactly 100 MP is allowed
        assertThat(tooManyPixels(10_001, 10_000)).isTrue()
        assertThat(tooManyPixels(Int.MAX_VALUE, Int.MAX_VALUE)).isTrue() // no Int overflow
    }

    @Test fun unreadableIsSkippedAndCounted() {
        val r = run(listOf("a", "x", "b", "y"), bad = setOf("x", "y"))
        assertThat(r.imported).isEqualTo(2)
        assertThat(r.skipped).isEqualTo(2)
    }

    @Test fun decoderThrowingOrOutOfMemoryIsSkipped() {
        val saver = FakeSaver()
        val r = runBlocking {
            importPhotos(listOf("a", "boom", "oom", "b"), { if (it == "boom") error("x") else if (it == "oom") throw OutOfMemoryError() else it.toByteArray() }, saver.save) { _, _ -> }
        }
        assertThat(r.imported).isEqualTo(2)
        assertThat(r.skipped).isEqualTo(2)
    }

    @Test fun orderIsKept() {
        val saver = FakeSaver()
        run(listOf("1", "2", "3"), saver = saver)
        assertThat(saver.calls.map { it.second }).containsExactly("1", "2", "3")
        assertThat(saver.calls.map { it.first }).containsExactly(null, "d", "d") // later pages go to the first one's document
    }

    @Test fun nothingImportedCreatesNoDocument() {
        val saver = FakeSaver()
        val r = run(listOf("x", "y"), bad = setOf("x", "y"), saver = saver)
        assertThat(saver.calls).isEmpty()
        assertThat(r).isEqualTo(ImportResult(null, 0, 2, null))
    }

    @Test fun firstSuccessCreatesDocument() {
        val saver = FakeSaver()
        val r = run(listOf("x", "b", "c"), bad = setOf("x"), saver = saver)
        assertThat(saver.calls.map { it.first }).containsExactly(null, "d") // the second item made the document
        assertThat(r.docId).isEqualTo("d")
        assertThat(r.firstPageId).isEqualTo("p1")
        assertThat(r.skipped).isEqualTo(1)
    }

    @Test fun failedSaveIsSkippedAndNextStillCreatesDocument() {
        val saver = FakeSaver(fail = setOf(0))
        val r = run(listOf("a", "b"), saver = saver)
        assertThat(saver.calls.map { it.first }).containsExactly(null, null)
        assertThat(r.imported).isEqualTo(1)
        assertThat(r.skipped).isEqualTo(1)
    }

    @Test fun progressCountsFinishedItems() {
        val p = mutableListOf<Pair<Int, Int>>()
        run(listOf("a", "x", "b"), bad = setOf("x"), progress = p)
        assertThat(p).containsExactly(0 to 3, 1 to 3, 2 to 3, 3 to 3)
    }
}
