// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import android.media.AudioManager
import io.github.kairi99.scanner.capture.AutoCapture
import io.github.kairi99.scanner.capture.AutoCaptureState
import io.github.kairi99.scanner.capture.CaptureResult
import io.github.kairi99.scanner.capture.ShownOutline
import io.github.kairi99.scanner.capture.area
import io.github.kairi99.scanner.capture.corners
import io.github.kairi99.scanner.imaging.Quad
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.StorageException
import kotlin.math.abs

/** Where the Auto/Manual choice is remembered. Settings uses the same setting ([AUTO_CAPTURE_KEY]). */
interface AutoCaptureSetting {
    fun get(): Boolean
    fun set(auto: Boolean)
}

/** SharedPreferences key of the Auto/Manual choice (true is Auto; the default is Manual, [AUTO_CAPTURE_DEFAULT]). Settings must use this key. */
const val AUTO_CAPTURE_KEY = "auto_capture"
const val AUTO_CAPTURE_DEFAULT = false

/** SharedPreferences key that records the version 1.1.0 switch to Manual ([migrateManualDefault]). */
const val MANUAL_DEFAULT_MIGRATED_KEY = "manual_default_migrated"

/** Once, on the first launch of 1.1.0: Manual for everyone, even if Auto was chosen before. Later choices are left alone. */
fun migrateManualDefault(isDone: () -> Boolean, markDone: () -> Unit, setting: AutoCaptureSetting) {
    if (isDone()) return
    setting.set(false)
    markDone()
}

/** What the camera is for: a new scan, more pages for an existing one, or one new photo for one side of a page. */
sealed interface CameraMode {
    data object New : CameraMode
    data class Add(val docId: String) : CameraMode
    data class Retake(val docId: String, val pageId: String, val side: CardSide) : CameraMode
}

/** What the status pill says. Text is chosen by the screen, so it follows the app language. */
sealed interface CameraPrompt {
    data object None : CameraPrompt
    data object FindPage : CameraPrompt
    data object RetakePage : CameraPrompt
    /** The front of an ID card is saved and the back is next. */
    data object ScanBack : CameraPrompt
    data object CardSaved : CameraPrompt
    data class HoldSteady(val progress: Float) : CameraPrompt
    data object MoveBack : CameraPrompt
    data object Saving : CameraPrompt
    data class Saved(val pageNumber: Int) : CameraPrompt
    /** Saved, but the whole photo was kept: the page edges were not found. */
    data object EdgesNotFound : CameraPrompt
    data object StorageFull : CameraPrompt
    data object SaveFailed : CameraPrompt
    data object PhotoFailed : CameraPrompt
}

/** Everything the screen draws from, as plain values. */
data class CameraUi(
    val auto: Boolean, val prompt: CameraPrompt, val pageCount: Int, val capturing: Boolean, val messageId: Int,
    val retake: Boolean = false, val leave: Boolean = false, val cardMode: Boolean = false,
) {
    /** The Document / ID card switch is hidden while retaking one photo. */
    val showModeSwitch get() = !retake
    /** The thumbnail shows a check instead of the page count while "Card saved" is showing. */
    val cardSaved get() = prompt == CameraPrompt.CardSaved

    /** The shutter works with or without a page; only a running save disables it. */
    val shutterEnabled get() = !capturing
    val canFinish get() = pageCount > 0 && !capturing && !retake
}

/** How a saved page is shown over the preview: all steps for the session's first page, only the shrink for later ones. */
enum class RevealKind { Full, Quick, None }

/** Nothing when Android's animations are off; the first capture of the session gets the full reveal. */
fun revealKind(capturesSoFar: Int, reducedMotion: Boolean) = when {
    reducedMotion -> RevealKind.None
    capturesSoFar == 0 -> RevealKind.Full
    else -> RevealKind.Quick
}

/** The blink plays only for a count that grew while the screen was showing, not for one left from before a rotation. */
fun shouldBlink(seenAtStart: Int, count: Int) = count > seenAtStart

/** How long the pill keeps this message, or null when it stays. */
fun messageMs(p: CameraPrompt): Long? = when (p) {
    is CameraPrompt.Saved, CameraPrompt.CardSaved -> 2500L
    CameraPrompt.StorageFull, CameraPrompt.SaveFailed, CameraPrompt.EdgesNotFound, CameraPrompt.PhotoFailed -> 6000L
    else -> null
}

/** The shutter sound only plays when the phone is not on silent or vibrate, unless the device must play it (the law in some countries). */
fun shouldPlayShutterSound(ringerMode: Int, mustPlay: Boolean = false) = mustPlay || ringerMode == AudioManager.RINGER_MODE_NORMAL

/** What the capture in progress will do. */
sealed interface CaptureKind {
    data object Page : CaptureKind
    data object CardFront : CaptureKind
    data class CardBack(val pageId: String) : CaptureKind
}

/**
 * [quadUsed] is the raw result that fired the capture. [shown] is the outline to draw (null for none); [fire] is true
 * when auto-capture asked for a photo; the capture has then already begun, so the caller only has to take the photo.
 */
class FrameUpdate(val shown: Quad?, val fire: Boolean, val quadUsed: Quad?)

/**
 * The camera screen's decisions, with no Android code, so they run in PC tests. Main thread only, except
 * [isCurrent] and [capturing], which the analysis thread may read.
 *
 * **Bindings.** Each binding gets a generation from [bind]. A result carries the generation of the binding that made
 * it, and [onResult] drops it when that is no longer the current one (also after [unbind]). A failed bind calls
 * [bindFailed], which forgets the key so the same view size can be tried again.
 *
 * **Captures.** Only one runs at a time ([beginCapture]). Every capture, automatic or manual, successful or not,
 * ends with [endCapture], which calls [AutoCapture.onCaptured] with the outline used. The first saved page gives
 * [docId]; later captures add to that document. A failed capture changes nothing about the pages.
 *
 * Auto-capture is fed the raw detection results (it applies its own qualifying rules); the outline drawn on screen
 * comes from [ShownOutline].
 */
class CameraSessionState(
    clock: () -> Long,
    private val setting: AutoCaptureSetting,
    private val autoCapture: AutoCapture = AutoCapture(clock),
    private val shownOutline: ShownOutline = ShownOutline(),
    val mode: CameraMode = CameraMode.New,
) {
    var autoMode = setting.get(); private set
    var docId: String? = (mode as? CameraMode.Add)?.docId; private set
    var pageCount = 0; private set

    /** The page saved last, which Edit opens first. */
    var latestPageId: String? = null; private set

    @Volatile var capturing = false; private set

    /** ID card mode (not remembered: every session starts in Document mode). Never on while retaking. */
    var cardMode = false; private set

    /** The card page whose back is expected next, or null. */
    var waitingCard: String? = null; private set

    /** Fixed by [beginCapture]; the caller picks the pipeline call from it. */
    var captureKind: CaptureKind = CaptureKind.Page; private set

    /** The reveal of the page saved last; [RevealKind.None] once a new capture, a close or an unbind ended it. [revealId] tells reveals apart. */
    var reveal = RevealKind.None; private set
    var revealId = 0; private set
    private var captures = 0

    /** True once the screen should be left: a close asked for during a save, or the one retake photo saved. */
    var shouldLeave = false; private set
    private var closePending = false
    private var retaken = false
    @Volatile private var generation = 0
    private var boundKey: List<Int>? = null
    private var shown: Quad? = null
    private var steadiness: Float? = null
    private var captureQuad: Quad? = null
    private var message: CameraPrompt? = null
    private var messageId = 0

    /** Starts a binding for [key] (view size and display rotation). Null when this key is already bound. */
    fun bind(key: List<Int>): Int? {
        if (key == boundKey) return null
        boundKey = key
        resetLive()
        return ++generation
    }

    /** The binding of [gen] failed. A newer binding's key is left alone. */
    fun bindFailed(gen: Int) {
        if (gen == generation) boundKey = null
    }

    /** The camera is released (screen stopped). Later results of the old binding are dropped. */
    fun unbind() {
        reveal = RevealKind.None
        boundKey = null
        generation++
        resetLive()
    }

    fun isCurrent(gen: Int) = gen == generation

    private fun resetLive() {
        autoCapture.reset(); shownOutline.reset()
        shown = null; steadiness = null
    }

    /** Back to Document leaves a card waiting for its back one-sided (allowed). */
    fun setCardMode(on: Boolean) {
        if (mode is CameraMode.Retake) return
        cardMode = on
        if (!on) waitingCard = null
    }

    fun setAuto(auto: Boolean) {
        autoMode = auto
        setting.set(auto)
        steadiness = null
        if (auto) autoCapture.reset()
    }

    /** Null when [gen] is not the current binding. */
    fun onResult(gen: Int, quad: Quad?): FrameUpdate? {
        if (gen != generation) return null
        shown = shownOutline.onResult(quad)
        steadiness = null
        var fire = false
        if (autoMode && !capturing) {
            when (val s = autoCapture.onResult(quad)) {
                is AutoCaptureState.Steadying -> steadiness = s.progress
                AutoCaptureState.Fire -> fire = beginCapture(quad)
                AutoCaptureState.Searching -> {}
            }
        }
        return FrameUpdate(shown, fire, quad)
    }

    /** The shutter button. True when a capture began (with the outline shown now); false while one is running. */
    fun manualShutter(): Boolean = beginCapture(shown)

    /** Add mode: the pages the document already has, so the count carries on from them. */
    fun existingPages(count: Int) { if (mode is CameraMode.Add) pageCount = count }

    /** Close or Back. True when the screen may leave now; during a save it leaves when [endCapture] runs instead. */
    fun requestClose(): Boolean {
        reveal = RevealKind.None
        if (!capturing) return true
        closePending = true
        return false
    }

    fun beginCapture(quad: Quad?): Boolean {
        if (capturing || retaken) return false // a retake takes exactly one photo
        capturing = true
        reveal = RevealKind.None
        captureKind = when {
            mode is CameraMode.Retake -> CaptureKind.Page
            waitingCard != null -> CaptureKind.CardBack(waitingCard!!)
            cardMode -> CaptureKind.CardFront
            else -> CaptureKind.Page
        }
        captureQuad = quad
        message = null
        steadiness = null
        return true
    }

    /** [result] is null when the photo could not be taken or read. */
    fun endCapture(result: CaptureResult?, reducedMotion: Boolean = false) {
        capturing = false
        autoCapture.onCaptured(captureQuad)
        captureQuad = null
        if (mode is CameraMode.Retake && result is CaptureResult.Saved) retaken = true
        if (closePending || retaken) shouldLeave = true
        message = when (result) {
            is CaptureResult.Saved -> if (mode is CameraMode.Retake) null else {
                reveal = if (shouldLeave) RevealKind.None else revealKind(captures++, reducedMotion) // leaving: the render would be wasted
                revealId++
                docId = result.document.id
                latestPageId = result.page.id
                pageCount = result.document.pages.size // a card is one page, front and back
                when (captureKind) {
                    CaptureKind.Page -> if (result.corners == null) CameraPrompt.EdgesNotFound else CameraPrompt.Saved(pageCount) // corners null: the whole photo was kept
                    CaptureKind.CardFront -> { if (cardMode) waitingCard = result.page.id; null } // the "scan the back" prompt shows
                    is CaptureKind.CardBack -> { waitingCard = null; CameraPrompt.CardSaved }
                }
            }
            is CaptureResult.Failed -> if (result.error is StorageException.NotFound && captureKind is CaptureKind.CardBack) {
                waitingCard = null // the card's page or document is gone: the next capture is a new front
                CameraPrompt.SaveFailed
            } else if (result.error is StorageException.NoSpace) CameraPrompt.StorageFull else CameraPrompt.SaveFailed
            null -> CameraPrompt.PhotoFailed
        }
        messageId++
    }

    /** The screen finished reveal [id]; an older reveal's end does nothing. */
    fun endReveal(id: Int) { if (id == revealId) reveal = RevealKind.None }

    /** Clears the message with [id]; a timer for an older message does nothing. */
    fun clearMessage(id: Int) {
        if (id == messageId) message = null
    }

    fun ui(): CameraUi {
        val q = shown
        val prompt = when {
            capturing -> CameraPrompt.Saving
            message != null -> message!!
            mode is CameraMode.Retake && (q == null || !shouldMoveBack(q) && steadiness == null) -> CameraPrompt.RetakePage
            waitingCard != null && steadiness == null && (q == null || !shouldMoveBack(q)) -> CameraPrompt.ScanBack
            q == null -> CameraPrompt.FindPage
            steadiness != null -> CameraPrompt.HoldSteady(steadiness!!)
            shouldMoveBack(q) -> CameraPrompt.MoveBack
            else -> CameraPrompt.None
        }
        return CameraUi(autoMode, prompt, pageCount, capturing, messageId, mode is CameraMode.Retake, shouldLeave, cardMode)
    }
}

/** Page area above this share of the frame means "Move back a little". */
const val MOVE_BACK_AREA = 0.85

/** Corners closer than this to a frame edge (the same margin [AutoCapture] uses) also mean "Move back a little". */
const val MOVE_BACK_MARGIN = 0.02

/**
 * True when the page covers more than 85% of the frame, or a corner is inside the 0.02 margin of any edge. [outline]
 * has relative positions (0 to 1), as [AutoCapture] uses. A corner exactly 0.02 from an edge still counts as fine,
 * because [AutoCapture] accepts it too. The edges are those of the full camera frame (no ViewPort crop), which can
 * reach slightly outside the visible preview.
 */
fun shouldMoveBack(outline: Quad): Boolean {
    val pts = outline.corners()
    return abs(area(pts)) > MOVE_BACK_AREA ||
        pts.any { !(it.x in MOVE_BACK_MARGIN..(1 - MOVE_BACK_MARGIN) && it.y in MOVE_BACK_MARGIN..(1 - MOVE_BACK_MARGIN)) }
}

enum class PermissionStage { Granted, AskFirst, Denied, DeniedForGood }

/** Camera permission: ask the first time, explain and offer a retry after one refusal, then only point to settings. */
fun permissionStage(granted: Boolean, showRationale: Boolean, asked: Boolean) = when {
    granted -> PermissionStage.Granted
    showRationale -> PermissionStage.Denied
    asked -> PermissionStage.DeniedForGood
    else -> PermissionStage.AskFirst
}
