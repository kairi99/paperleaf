// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.storage.DocumentEntry
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.FileOps
import io.github.kairi99.scanner.storage.RealFileOps
import io.github.kairi99.scanner.storage.StorageException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.coroutineContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Fails every photo write with "no space" while [full] is true; everything else is the real file layer. */
private class FullDisk : FileOps by RealFileOps {
    var full = false
    override fun writePhoto(tmp: File, body: (File) -> Unit) {
        if (full) throw IOException("No space left on device")
        RealFileOps.writePhoto(tmp, body)
    }
}

class CapturePipelineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ids = AtomicLong()
    private val disk = FullDisk()
    private val store by lazy { DocumentStore(tmp.root, { 1_000 }, disk, { UUID(0, ids.incrementAndGet()) }) }

    // A JPEG-looking byte string with values that would change if anything re-encoded or rotated it.
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
    private val quad = Quad(Point(0.1, 0.2), Point(0.9, 0.2), Point(0.9, 0.8), Point(0.1, 0.8))
    private val quadValues = listOf(0.1, 0.2, 0.9, 0.2, 0.9, 0.8, 0.1, 0.8)

    private fun pipeline(detect: (ByteArray, Int) -> Quad? = { _, _ -> quad }) =
        CapturePipeline(store, Dispatchers.Unconfined, { "New scan" }, detect)

    private fun capture(p: CapturePipeline, docId: String? = null, bytes: ByteArray = jpeg, rotation: Int = 0) =
        runBlocking { p.capture(docId, bytes, rotation) }

    private fun photoFile(r: CaptureResult.Saved) =
        File(tmp.root, "documents/${r.document.id}/${r.page.photo}")

    @Test fun withoutDocumentIdCreatesDocumentWithDefaultName() {
        val r = capture(pipeline()) as CaptureResult.Saved
        assertThat(r.document.name).isEqualTo("New scan")
        assertThat(r.document.pages).containsExactly(r.page)
    }

    @Test fun savesOriginalJpegBytesUnchanged() {
        val r = capture(pipeline(), rotation = 90) as CaptureResult.Saved
        assertThat(photoFile(r).readBytes()).isEqualTo(jpeg)
        assertThat(r.page.rotation).isEqualTo(0) // the rotation is not stored; the saved file is never rotated
    }

    @Test fun cornersComeFromDetectionAndNullWhenNoPageFound() {
        val found = capture(pipeline()) as CaptureResult.Saved
        assertThat(found.corners).isEqualTo(quadValues)
        assertThat(found.page.corners).isEqualTo(quadValues)
        assertThat(found.detectionFailed).isFalse()

        val none = capture(pipeline { _, _ -> null }) as CaptureResult.Saved
        assertThat(none.corners).isNull()
        assertThat(none.page.corners).isNull()
        assertThat(none.detectionFailed).isFalse()
        assertThat(photoFile(none).readBytes()).isEqualTo(jpeg)
    }

    @Test fun exifRotationIsPassedToDetectionOnceAndUnchanged() {
        val seen = mutableListOf<Pair<List<Byte>, Int>>()
        capture(pipeline { b, r -> seen += b.toList() to r; quad }, rotation = 270)
        assertThat(seen).containsExactly(jpeg.toList() to 270)
    }

    @Test fun secondCaptureAddsToSameDocument() {
        val p = pipeline()
        val first = capture(p) as CaptureResult.Saved
        val second = capture(p, first.document.id, byteArrayOf(9, 8, 7)) as CaptureResult.Saved
        assertThat(second.document.id).isEqualTo(first.document.id)
        assertThat(second.document.pages).hasSize(2)
        assertThat(second.document.pages[0]).isEqualTo(first.page)
        assertThat(photoFile(second).readBytes()).isEqualTo(byteArrayOf(9, 8, 7))
        assertThat(store.list()).hasSize(1)
    }

    @Test fun detectionThatThrowsStillSavesPage() {
        val r = capture(pipeline { _, _ -> throw IllegalStateException("model closed") }) as CaptureResult.Saved
        assertThat(r.detectionFailed).isTrue()
        assertThat(r.corners).isNull()
        assertThat(photoFile(r).readBytes()).isEqualTo(jpeg)
    }

    @Test fun storageFailureGivesFailedAndKeepsEarlierPages() {
        val p = pipeline()
        val first = capture(p) as CaptureResult.Saved
        disk.full = true
        val r = capture(p, first.document.id)
        assertThat((r as CaptureResult.Failed).error).isInstanceOf(StorageException.NoSpace::class.java)
        val saved = (store.list().single() as DocumentEntry.Ok).doc
        assertThat(saved.pages).containsExactly(first.page)
    }

    @Test fun unknownDocumentGivesNotFound() {
        val r = capture(pipeline(), UUID(1, 1).toString())
        assertThat((r as CaptureResult.Failed).error).isInstanceOf(StorageException.NotFound::class.java)
    }

    @Test fun invalidCornersAreStoredAsNullNotFixed() {
        fun q(x: Double) = Quad(Point(x, 0.1), Point(0.9, 0.1), Point(0.9, 0.9), Point(0.1, 0.9))
        for (bad in listOf(-0.001, 1.001, Double.NaN, Double.POSITIVE_INFINITY)) {
            val r = capture(pipeline { _, _ -> q(bad) }) as CaptureResult.Saved
            assertThat(r.corners).describedAs("x=$bad").isNull()
            assertThat(r.page.corners).isNull()
            assertThat(r.detectionFailed).isFalse()
        }
        val edge = capture(pipeline { _, _ -> q(0.0) }) as CaptureResult.Saved
        assertThat(edge.corners).isNotNull() // exactly 0 and 1 are valid
    }

    @Test fun badRotationIsRejectedBeforeAnyWork() {
        val calls = AtomicInteger()
        val p = pipeline { _, _ -> calls.incrementAndGet(); quad }
        for (bad in listOf(-90, 45, 360, 1)) {
            assertThatThrownBy { capture(p, rotation = bad) }.isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThat(calls.get()).isZero()
        assertThat(store.list()).isEmpty()
    }

    @Test fun saveFinishesAfterCancel() {
        val job = runBlocking {
            val j = launch(start = CoroutineStart.UNDISPATCHED) {
                val me = coroutineContext[Job]!!
                // The caller is cancelled in the middle of capture, before the page is saved.
                pipeline { _, _ -> me.cancel(); quad }.capture(null, jpeg, 0)
            }
            j.join()
            j
        }
        assertThat(job.isCancelled).isTrue()
        val doc = (store.list().single() as DocumentEntry.Ok).doc
        assertThat(doc.pages).hasSize(1)
        assertThat(File(tmp.root, "documents/${doc.id}/${doc.pages[0].photo}").readBytes()).isEqualTo(jpeg)
    }

    @Test fun retakeReplacesOnlyThatPhotoAfterSaving() {
        val p = pipeline()
        val first = capture(p) as CaptureResult.Saved
        val newBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9, 9, 0xFF.toByte(), 0xD9.toByte())
        val r = runBlocking { p.retake(first.document.id, first.page.id, io.github.kairi99.scanner.storage.CardSide.FRONT, newBytes, 0) } as CaptureResult.Saved
        assertThat(r.document.pages).hasSize(1)
        assertThat(r.page.id).isEqualTo(first.page.id)
        assertThat(photoFile(r).readBytes()).isEqualTo(newBytes)
        assertThat(photoFile(first)).doesNotExist()
        assertThat(r.page.detectedCorners).isEqualTo(quadValues)
    }

    @Test fun retakeFailureKeepsOldPhoto() {
        val p = pipeline()
        val first = capture(p) as CaptureResult.Saved
        disk.full = true
        val r = runBlocking { p.retake(first.document.id, first.page.id, io.github.kairi99.scanner.storage.CardSide.FRONT, jpeg, 0) }
        disk.full = false
        assertThat(r).isInstanceOf(CaptureResult.Failed::class.java)
        assertThat(photoFile(first).readBytes()).isEqualTo(jpeg)
    }

    @Test fun cardFrontIsStoredAsCardInTheSameWrite() {
        val front = runBlocking { pipeline().capture(null, jpeg, 0, idCard = true) } as CaptureResult.Saved
        assertThat(front.page.idCard).isTrue()
        val reloaded = (store.get(front.document.id)).pages.single()
        assertThat(reloaded.idCard).isTrue()
        assertThat(capture(pipeline()).let { (it as CaptureResult.Saved).page.idCard }).isFalse()
    }

    @Test fun captureBackAttachesToThatPage() {
        val p = pipeline()
        val front = runBlocking { p.capture(null, jpeg, 0, idCard = true) } as CaptureResult.Saved
        val back = runBlocking { p.captureBack(front.document.id, front.page.id, jpeg, 0) } as CaptureResult.Saved
        assertThat(back.document.pages).hasSize(1)
        assertThat(back.page.back).isNotNull()
        assertThat(back.page.back!!.corners).isEqualTo(quadValues)
    }

    @Test fun captureBackFailureLeavesCardOneSided() {
        val p = pipeline()
        val front = runBlocking { p.capture(null, jpeg, 0, idCard = true) } as CaptureResult.Saved
        disk.full = true
        val r = runBlocking { p.captureBack(front.document.id, front.page.id, jpeg, 0) }
        assertThat(r).isInstanceOf(CaptureResult.Failed::class.java)
        assertThat(store.get(front.document.id).pages.single().back).isNull()
    }
}
