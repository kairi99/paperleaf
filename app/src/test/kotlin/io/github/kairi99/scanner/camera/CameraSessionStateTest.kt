// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import android.media.AudioManager
import io.github.kairi99.scanner.capture.CaptureResult
import io.github.kairi99.scanner.imaging.Point
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.StorageException
import io.github.kairi99.scanner.storage.StoredDocument
import io.github.kairi99.scanner.storage.StoredPage
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import java.io.IOException

private class FakeSetting(var value: Boolean? = null) : AutoCaptureSetting {
    override fun get() = value ?: true
    override fun set(auto: Boolean) { value = auto }
}

private fun rect(x0: Double, y0: Double, x1: Double, y1: Double) =
    Quad(Point(x0, y0), Point(x1, y0), Point(x1, y1), Point(x0, y1))

class CameraSessionStateTest {
    private var now = 0L
    private val setting = FakeSetting()
    private val page = rect(0.2, 0.2, 0.8, 0.8)
    private fun state(s: FakeSetting = setting) = CameraSessionState({ now }, s)

    private fun saved(docId: String, pages: Int) = CaptureResult.Saved(
        StoredDocument(id = docId, name = "n", createdAt = 0, pages = (1..pages).map { StoredPage("p$it", "page-$it.jpg", null) }),
        StoredPage("p$pages", "page-$pages.jpg", null), List(8) { 0.5 }, false, // corners found, so "Page N saved"
    )

    /** Feeds the same page every 100 ms for [ms]; returns the first update that asked for a capture. */
    private fun feed(s: CameraSessionState, gen: Int, ms: Long, quad: Quad? = page): FrameUpdate? {
        var fired: FrameUpdate? = null
        repeat((ms / 100 + 1).toInt()) {
            val u = s.onResult(gen, quad)
            if (u?.fire == true && fired == null) fired = u
            now += 100
        }
        return fired
    }

    // ---- binding generations ----

    @Test fun staleResultFromOldBindingIsIgnored() {
        val s = state()
        val old = s.bind(listOf(1080, 1920, 0))!!
        val new = s.bind(listOf(1920, 1080, 1))!!
        assertThat(new).isGreaterThan(old)
        assertThat(s.onResult(old, page)).isNull()
        assertThat(s.onResult(new, page)).isNotNull()
        assertThat(s.isCurrent(old)).isFalse()
    }

    @Test fun bindingTheSameKeyAgainDoesNothing() {
        val s = state()
        assertThat(s.bind(listOf(1, 2, 3))).isNotNull()
        assertThat(s.bind(listOf(1, 2, 3))).isNull()
    }

    @Test fun failedRebindCanRetrySameKey() {
        val s = state()
        val key = listOf(1080, 1920, 0)
        val gen = s.bind(key)!!
        s.bindFailed(gen)
        assertThat(s.bind(key)).isNotNull()
    }

    @Test fun lateFailureOfAnOldBindingDoesNotForgetTheCurrentKey() {
        val s = state()
        val old = s.bind(listOf(1, 1, 0))!!
        s.bind(listOf(2, 2, 0))
        s.bindFailed(old)
        assertThat(s.bind(listOf(2, 2, 0))).isNull()
    }

    @Test fun resultsAfterUnbindAreIgnoredAndTheSameKeyBindsAgain() {
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        s.unbind()
        assertThat(s.onResult(gen, page)).isNull()
        assertThat(s.bind(listOf(1, 1, 0))).isNotNull()
    }

    @Test fun bindingClearsTheShownOutline() {
        val s = state()
        val g1 = s.bind(listOf(1, 1, 0))!!
        s.onResult(g1, page); assertThat(s.onResult(g1, page)!!.shown).isNotNull()
        val g2 = s.bind(listOf(2, 2, 0))!!
        assertThat(s.onResult(g2, page)!!.shown).isNull() // needs two agreeing results again
    }

    // ---- shutter, Done, pages ----

    @Test fun doneDisabledWithoutPages() {
        val s = state()
        assertThat(s.ui().canFinish).isFalse()
        s.beginCapture(null); s.endCapture(saved("d", 1))
        assertThat(s.ui().canFinish).isTrue()
    }

    @Test fun doneIsDisabledWhileASaveIsRunning() {
        val s = state()
        s.beginCapture(null); s.endCapture(saved("d", 1))
        s.manualShutter()
        assertThat(s.ui().canFinish).isFalse()
    }

    @Test fun shutterWorksWithoutPage() {
        val s = state()
        s.bind(listOf(1, 1, 0))
        assertThat(s.ui().shutterEnabled).isTrue()
        assertThat(s.manualShutter()).isTrue()
        assertThat(s.ui().shutterEnabled).isFalse()
    }

    @Test fun firstCaptureCreatesTheDocumentAndLaterOnesAddToIt() {
        val s = state()
        assertThat(s.docId).isNull() // the pipeline creates a document when it gets null
        s.beginCapture(null); s.endCapture(saved("doc-1", 1))
        assertThat(s.docId).isEqualTo("doc-1")
        s.beginCapture(null); s.endCapture(saved("doc-1", 2))
        assertThat(s.docId).isEqualTo("doc-1")
        assertThat(s.ui().pageCount).isEqualTo(2)
    }

    @Test fun onlyOneCaptureRunsAtATime() {
        val s = state()
        assertThat(s.beginCapture(null)).isTrue()
        assertThat(s.beginCapture(null)).isFalse()
        assertThat(s.manualShutter()).isFalse()
        val gen = s.bind(listOf(1, 1, 0))!!
        s.beginCapture(null) // still busy after a rebind
        assertThat(feed(s, gen, 3000)).isNull() // auto-capture does not fire while saving
        s.endCapture(saved("d", 1))
        assertThat(s.manualShutter()).isTrue()
    }

    @Test fun failedCaptureKeepsTheSessionAndPageCount() {
        val s = state()
        s.beginCapture(null); s.endCapture(saved("doc", 1))
        s.beginCapture(null); s.endCapture(CaptureResult.Failed(StorageException.NoSpace(IOException("full"))))
        assertThat(s.docId).isEqualTo("doc")
        assertThat(s.ui().pageCount).isEqualTo(1)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.StorageFull)
        assertThat(s.manualShutter()).isTrue()
    }

    @Test fun otherFailuresNeverSaySaved() {
        val s = state()
        s.beginCapture(null); s.endCapture(CaptureResult.Failed(StorageException.WriteFailed(IOException("x"))))
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.SaveFailed)
        assertThat(s.ui().pageCount).isEqualTo(0)
        s.beginCapture(null); s.endCapture(null) // the camera or file read failed before saving
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.PhotoFailed)
        assertThat(s.docId).isNull()
    }

    // ---- auto and manual ----

    @Test fun autoModeIsRememberedAndDefaultsToAuto() {
        assertThat(state().autoMode).isTrue()
        val s = state(); s.setAuto(false)
        assertThat(setting.value).isFalse()
        assertThat(state().autoMode).isFalse() // a new session sees the saved choice
        s.setAuto(true)
        assertThat(state().autoMode).isTrue()
    }

    @Test fun autoFiresAfterASteadyPageAndOnlyInAutoMode() {
        val manual = state(FakeSetting(false))
        val mg = manual.bind(listOf(1, 1, 0))!!
        assertThat(feed(manual, mg, 3000)).isNull()
        now = 0
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        val fired = feed(s, gen, 3000)
        assertThat(fired).isNotNull()
        assertThat(s.ui().capturing).isTrue() // the capture has already begun
        assertThat(fired!!.quadUsed).isEqualTo(page)
    }

    @Test fun autoCaptureUsesUnfilteredQuad() {
        // the page wobbles by a pixel or two (under auto-capture's limit); the capture and the shutter get the raw
        // quads. Only the screen's outline goes through OutlineFilter, which would give a different quad.
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        val smoother = io.github.kairi99.scanner.detection.OutlineFilter({ now })
        var raw = page
        var smoothed: Quad? = null
        var fired: FrameUpdate? = null
        var i = 0
        while (fired == null && i < 100) {
            val d = if (i % 2 == 0) 0.002 else -0.002
            raw = rect(0.2 + d, 0.2 - d, 0.8 + d, 0.8 - d)
            smoothed = smoother.filter(raw)
            val u = s.onResult(gen, raw)!!
            if (u.fire) fired = u
            now += 100; i++
        }
        assertThat(fired).isNotNull()
        assertThat(fired!!.quadUsed).isEqualTo(raw)
        assertThat(fired.shown).isEqualTo(raw)
        assertThat(smoothed).isNotEqualTo(raw)
        s.endCapture(saved("d", 1))
    }

    @Test fun onCapturedIsCalledAfterAManualCapture() {
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        feed(s, gen, 300) // shows the outline, not yet steady for a second
        assertThat(s.manualShutter()).isTrue()
        s.endCapture(saved("d", 1))
        // After onCaptured the same page must not be taken again (it stays quiet until the page changes or leaves).
        assertThat(feed(s, gen, 3000)).isNull()
    }

    @Test fun withoutACaptureTheSamePageWouldFire() {
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        feed(s, gen, 300)
        assertThat(feed(s, gen, 3000)).isNotNull()
    }

    @Test fun onCapturedIsAlsoCalledAfterAFailedCapture() {
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        val fired = feed(s, gen, 3000)!!
        assertThat(fired).isNotNull()
        s.endCapture(CaptureResult.Failed(StorageException.NoSpace(IOException("full"))))
        assertThat(feed(s, gen, 3000)).isNull() // not stuck "waiting for the capture", and not an instant retry either
    }

    @Test fun switchingToAutoResetsAutoCapture() {
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        s.manualShutter(); s.endCapture(saved("d", 1))
        assertThat(feed(s, gen, 3000)).isNull()
        s.setAuto(false); s.setAuto(true)
        assertThat(feed(s, gen, 3000)).isNotNull()
    }

    // ---- prompts ----

    @Test fun promptsFollowTheState() {
        val s = state(FakeSetting(false))
        val gen = s.bind(listOf(1, 1, 0))!!
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.FindPage)
        s.onResult(gen, page); s.onResult(gen, page)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.None) // manual, page found: nothing to say
        val close = rect(0.03, 0.03, 0.97, 0.97)
        s.onResult(gen, close); s.onResult(gen, close)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.MoveBack)
        s.manualShutter()
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saving)
        s.endCapture(saved("d", 3))
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saved(3))
    }

    @Test fun holdSteadyShowsProgress() {
        val s = state()
        val gen = s.bind(listOf(1, 1, 0))!!
        s.onResult(gen, page); now += 500; s.onResult(gen, page)
        val p = s.ui().prompt as CameraPrompt.HoldSteady
        assertThat(p.progress).isBetween(0.4f, 0.6f)
    }

    @Test fun messageStaysUntilClearedByItsOwnId() {
        val s = state()
        s.beginCapture(null); s.endCapture(saved("d", 1))
        val id = s.ui().messageId
        s.clearMessage(id + 1) // an older timer must not clear a newer message
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saved(1))
        s.clearMessage(id)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.FindPage)
    }

    @Test fun cameraPermissionStages() {
        assertThat(permissionStage(granted = true, showRationale = false, asked = true)).isEqualTo(PermissionStage.Granted)
        assertThat(permissionStage(false, false, false)).isEqualTo(PermissionStage.AskFirst)
        assertThat(permissionStage(false, true, true)).isEqualTo(PermissionStage.Denied)
        assertThat(permissionStage(false, false, true)).isEqualTo(PermissionStage.DeniedForGood)
    }

    // ---- modes and closing ----

    private val retake = CameraMode.Retake("d1", "p1", CardSide.FRONT)
    private fun retakeState() = CameraSessionState({ now }, setting, mode = retake)

    @Test fun retakeTakesOnePhotoThenFinishes() {
        val s = retakeState()
        val gen = s.bind(listOf(1, 2, 3))!!
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.RetakePage)
        assertThat(s.ui().canFinish).isFalse()
        assertThat(s.manualShutter()).isTrue()
        s.endCapture(saved("d1", 2))
        assertThat(s.shouldLeave).isTrue()
        assertThat(s.ui().leave).isTrue()
        assertThat(s.manualShutter()).isFalse() // no second photo, manual or automatic
        assertThat(feed(s, gen, 3000)).isNull()
    }

    @Test fun retakeAutoCaptureWorksOnce() {
        val s = retakeState()
        val gen = s.bind(listOf(1, 2, 3))!!
        assertThat(feed(s, gen, 3000)).isNotNull()
        s.endCapture(saved("d1", 2))
        assertThat(s.shouldLeave).isTrue()
    }

    @Test fun retakeFailureStaysAndCanTryAgain() {
        val s = retakeState()
        s.manualShutter()
        s.endCapture(CaptureResult.Failed(StorageException.WriteFailed(IOException("x"))))
        assertThat(s.shouldLeave).isFalse()
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.SaveFailed)
        assertThat(s.manualShutter()).isTrue()
    }

    @Test fun retakeCancelChangesNothing() {
        val s = retakeState()
        assertThat(s.requestClose()).isTrue()
        assertThat(s.shouldLeave).isFalse()
        assertThat(s.docId).isNull()
        assertThat(s.pageCount).isEqualTo(0)
        assertThat(s.latestPageId).isNull()
    }

    @Test fun addModeUsesExistingDocument() {
        val s = CameraSessionState({ now }, setting, mode = CameraMode.Add("d1"))
        s.existingPages(2)
        assertThat(s.docId).isEqualTo("d1") // captures go to this document, never a new one
        assertThat(s.pageCount).isEqualTo(2)
        s.manualShutter()
        s.endCapture(saved("d1", 3))
        assertThat(s.docId).isEqualTo("d1")
        assertThat(s.pageCount).isEqualTo(3)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saved(3))
    }

    @Test fun addModeFailureKeepsDocumentAndCount() {
        val s = CameraSessionState({ now }, setting, mode = CameraMode.Add("d1"))
        s.existingPages(2)
        s.manualShutter()
        s.endCapture(CaptureResult.Failed(StorageException.NotFound("d1")))
        assertThat(s.docId).isEqualTo("d1")
        assertThat(s.pageCount).isEqualTo(2)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.SaveFailed)
    }

    @Test fun closeWaitsForSave() {
        val s = state()
        s.manualShutter()
        assertThat(s.requestClose()).isFalse()
        assertThat(s.shouldLeave).isFalse()
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saving)
        s.endCapture(saved("d1", 1))
        assertThat(s.shouldLeave).isTrue()
        val idle = state()
        assertThat(idle.requestClose()).isTrue()
        assertThat(idle.shouldLeave).isFalse()
    }

    // ---- ID card mode ----

    private fun card() = state().also { it.setCardMode(true) }
    private fun front(s: CameraSessionState, doc: String = "d", pages: Int = 1) { s.beginCapture(null); s.endCapture(saved(doc, pages)) }

    @Test fun cardFrontThenBackMakesOnePage() {
        val s = card()
        assertThat(s.beginCapture(null)).isTrue()
        assertThat(s.captureKind).isEqualTo(CaptureKind.CardFront)
        s.endCapture(saved("d", 1))
        assertThat(s.waitingCard).isEqualTo("p1")
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.ScanBack)
        s.beginCapture(null)
        assertThat(s.captureKind).isEqualTo(CaptureKind.CardBack("p1"))
        s.endCapture(saved("d", 1)) // the back joins the same page: still one page
        assertThat(s.pageCount).isEqualTo(1)
        assertThat(s.waitingCard).isNull()
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.CardSaved)
        assertThat(s.ui().cardSaved).isTrue()
        s.clearMessage(s.ui().messageId)
        assertThat(s.ui().prompt).isNotEqualTo(CameraPrompt.ScanBack)
    }

    @Test fun backNotFoundClearsWaitingCard() {
        val s = card()
        front(s)
        s.beginCapture(null)
        s.endCapture(CaptureResult.Failed(StorageException.NotFound("d")))
        assertThat(s.waitingCard).isNull()
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.SaveFailed)
        s.beginCapture(null)
        assertThat(s.captureKind).isEqualTo(CaptureKind.CardFront)
    }

    @Test fun thirdCaptureStartsNewCard() {
        val s = card()
        front(s); front(s) // front, back
        s.beginCapture(null)
        assertThat(s.captureKind).isEqualTo(CaptureKind.CardFront)
        s.endCapture(saved("d", 2))
        assertThat(s.waitingCard).isEqualTo("p2")
        assertThat(s.pageCount).isEqualTo(2)
    }

    @Test fun doneAfterFrontKeepsOneSidedCard() {
        val s = card()
        front(s)
        assertThat(s.ui().canFinish).isTrue()
        assertThat(s.latestPageId).isEqualTo("p1")
        assertThat(s.waitingCard).isEqualTo("p1") // nothing removes the page; the store keeps it one-sided
    }

    @Test fun documentModeUnaffected() {
        val s = state()
        s.beginCapture(null)
        assertThat(s.captureKind).isEqualTo(CaptureKind.Page)
        s.endCapture(saved("d", 1))
        assertThat(s.waitingCard).isNull()
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saved(1))
        assertThat(s.ui().cardMode).isFalse()
    }

    @Test fun switchingToDocumentLeavesOneSidedCard() {
        val s = card()
        front(s)
        s.setCardMode(false)
        assertThat(s.waitingCard).isNull()
        s.beginCapture(null)
        assertThat(s.captureKind).isEqualTo(CaptureKind.Page)
        s.endCapture(saved("d", 2))
        assertThat(s.pageCount).isEqualTo(2)
    }

    @Test fun switchingToDocumentDuringAFrontSaveLeavesItOneSided() {
        val s = card()
        s.beginCapture(null)
        s.setCardMode(false)
        s.endCapture(saved("d", 1))
        assertThat(s.waitingCard).isNull()
    }

    @Test fun retakeHidesModeSwitch() {
        val s = CameraSessionState({ now }, setting, mode = CameraMode.Retake("d", "p1", CardSide.FRONT))
        s.setCardMode(true)
        assertThat(s.cardMode).isFalse()
        assertThat(s.ui().showModeSwitch).isFalse()
        assertThat(state().ui().showModeSwitch).isTrue()
    }

    @Test fun backFailureKeepsWaiting() {
        val s = card()
        front(s)
        s.beginCapture(null)
        s.endCapture(CaptureResult.Failed(StorageException.WriteFailed(IOException("x"))))
        assertThat(s.waitingCard).isEqualTo("p1")
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.SaveFailed)
        s.clearMessage(s.ui().messageId)
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.ScanBack)
        s.beginCapture(null)
        assertThat(s.captureKind).isEqualTo(CaptureKind.CardBack("p1")) // try again
    }

    @Test fun cardCountsAsOnePage() {
        val s = card()
        front(s, pages = 1); front(s, pages = 1) // card 1: front, back
        front(s, pages = 2) // card 2 front
        assertThat(s.pageCount).isEqualTo(2)
        assertThat(s.ui().pageCount).isEqualTo(2)
    }

    @Test fun backNeedsRearmAfterFront() {
        val s = card()
        val gen = s.bind(listOf(1, 1, 0))!!
        assertThat(feed(s, gen, 1500)).isNotNull() // auto fires for the front
        s.endCapture(saved("d", 1))
        assertThat(feed(s, gen, 3000)).isNull() // the same outline, even after the content changed: no second photo
        feed(s, gen, 700, quad = null) // the card leaves the view for the 600 ms gap
        assertThat(feed(s, gen, 1500)).isNotNull() // flipped and back in view: auto fires for the back
        assertThat(s.captureKind).isEqualTo(CaptureKind.CardBack("p1"))
    }

    // ---- capture feedback ----

    private fun capture(s: CameraSessionState, result: CaptureResult?, reducedMotion: Boolean = false) {
        assertThat(s.beginCapture(null)).isTrue()
        s.endCapture(result, reducedMotion)
    }

    @Test fun firstCaptureGetsFullReveal() {
        val s = state()
        capture(s, saved("d", 1))
        assertThat(s.reveal).isEqualTo(RevealKind.Full)
    }

    @Test fun laterCapturesGetQuickReveal() {
        val s = state()
        capture(s, saved("d", 1))
        capture(s, saved("d", 2))
        assertThat(s.reveal).isEqualTo(RevealKind.Quick)
    }

    @Test fun retakeGetsNoReveal() {
        val s = CameraSessionState({ now }, setting, mode = CameraMode.Retake("d", "p1", CardSide.FRONT))
        capture(s, saved("d", 1))
        assertThat(s.reveal).isEqualTo(RevealKind.None)
    }

    @Test fun reducedMotionSkipsReveal() {
        val s = state()
        capture(s, saved("d", 1), reducedMotion = true)
        assertThat(s.reveal).isEqualTo(RevealKind.None)
        assertThat(s.pageCount).isEqualTo(1)
    }

    @Test fun newCaptureEndsReveal() {
        val s = state()
        capture(s, saved("d", 1))
        assertThat(s.beginCapture(null)).isTrue()
        assertThat(s.reveal).isEqualTo(RevealKind.None)
    }

    @Test fun closeEndsReveal() {
        val s = state()
        capture(s, saved("d", 1))
        assertThat(s.requestClose()).isTrue()
        assertThat(s.reveal).isEqualTo(RevealKind.None)
    }

    @Test fun closePendingGetsNoReveal() {
        val s = state()
        s.manualShutter()
        assertThat(s.requestClose()).isFalse() // the save is still running
        s.endCapture(saved("d", 1))
        assertThat(s.shouldLeave).isTrue()
        assertThat(s.reveal).isEqualTo(RevealKind.None)
    }

    @Test fun soundWhenRequiredByDevice() {
        assertThat(shouldPlayShutterSound(AudioManager.RINGER_MODE_SILENT, mustPlay = true)).isTrue()
        assertThat(shouldPlayShutterSound(AudioManager.RINGER_MODE_VIBRATE, mustPlay = true)).isTrue()
    }

    @Test fun noSoundWhenRingerNotNormal() {
        assertThat(shouldPlayShutterSound(AudioManager.RINGER_MODE_NORMAL)).isTrue()
        assertThat(shouldPlayShutterSound(AudioManager.RINGER_MODE_VIBRATE)).isFalse()
        assertThat(shouldPlayShutterSound(AudioManager.RINGER_MODE_SILENT)).isFalse()
    }

    @Test fun edgesNotFoundShowsHint() {
        val s = state()
        capture(s, saved("d", 1).copy(corners = null))
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.EdgesNotFound)
        assertThat(s.pageCount).isEqualTo(1)
        assertThat(messageMs(CameraPrompt.EdgesNotFound)).isEqualTo(6000L)
        assertThat(messageMs(CameraPrompt.Saved(1))).isEqualTo(2500L)
        capture(s, saved("d", 2))
        assertThat(s.ui().prompt).isEqualTo(CameraPrompt.Saved(2))
    }

    @Test fun blinkOnlyWhenCountChangesWhileShown() {
        assertThat(shouldBlink(seenAtStart = 3, count = 3)).isFalse() // screen came back (rotation, Edit)
        assertThat(shouldBlink(seenAtStart = 3, count = 4)).isTrue()
    }
}

class ManualDefaultMigrationTest {
    @Test fun firstLaunchTurnsAutoOffOnceAndKeepsLaterChoice() {
        val setting = FakeSetting(true) // Auto chosen under 1.0.x
        var done = false
        val run = { migrateManualDefault({ done }, { done = true }, setting) }
        run()
        assertThat(setting.value).isFalse()
        assertThat(done).isTrue()
        setting.set(true) // the user turns it back on
        run() // next launch
        assertThat(setting.value).isTrue()
    }

    @Test fun defaultIsManual() {
        assertThat(AUTO_CAPTURE_DEFAULT).isFalse()
    }
}
