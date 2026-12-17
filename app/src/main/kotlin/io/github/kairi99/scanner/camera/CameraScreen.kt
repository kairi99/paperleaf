// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.kairi99.scanner.nav.thumbnailEditRoute
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.detection.OUTLINE_GLIDE_MS
import io.github.kairi99.scanner.detection.lerpQuad
import io.github.kairi99.scanner.detection.mapQuadToView
import io.github.kairi99.scanner.ui.components.LoadingRing
import io.github.kairi99.scanner.ui.components.ClearIcon
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.ClearText
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SegmentedControl
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing
import io.github.kairi99.scanner.ui.theme.IconRole
import io.github.kairi99.scanner.ui.theme.TextRole
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val OUTLINE_MOVE_MS = OUTLINE_GLIDE_MS // one detection result interval at about 9 results a second
private const val BLINK_MS = 150
private const val SWEEP_MS = 700
private const val SHRINK_MS = 350

/**
 * The camera screen (mockup screen 2): live outline, Auto or Manual capture, thumbnail with page count, and Done. It
 * needs the app's theme above it. The Document / ID card switch is shown unless retaking. Saved pages are already
 * stored, so [onClose] and [onDone] lose nothing.
 *
 * Each time the screen is opened it starts a new session (a new first document). The session survives rotation and is
 * cleared with the navigation entry.
 */
@Composable
fun CameraScreen(mode: CameraMode, onDone: (docId: String, pageId: String) -> Unit, onOpenEdit: (route: String) -> Unit, onClose: () -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    // Belongs to the camera's navigation entry: cleared when the entry is left, so each visit is a new session.
    val vm = viewModel<CameraViewModel>(factory = viewModelFactory { initializer { CameraViewModel(activity.application as PaperleafApp, mode) } })

    // Close and system Back wait while a photo is being saved; the screen then leaves by itself (ui.leave).
    val close = { if (vm.requestClose()) onClose() }
    BackHandler(onBack = close)
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(vm.ui.leave) { if (vm.ui.leave) currentOnClose() }

    var asked by rememberSaveable { mutableStateOf(false) }
    fun currentStage() = permissionStage(
        activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA), asked,
    )
    var stage by remember { mutableStateOf(currentStage()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { stage = currentStage() }
    val recheck by rememberUpdatedState { stage = currentStage() }
    DisposableEffect(activity) { // also covers coming back from Android's settings
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) recheck() }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (stage == PermissionStage.AskFirst) { asked = true; launcher.launch(Manifest.permission.CAMERA) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) { // dark surround in both themes
        when {
            vm.setupFailed -> Problem(stringResource(R.string.camera_error_detector), close)
            stage == PermissionStage.Granted -> CameraContent(activity, vm, { if (mode is CameraMode.New) vm.doneTarget()?.let { (d, p) -> onDone(d, p) } else close() }, onOpenEdit, close)
            stage == PermissionStage.AskFirst -> Box(Modifier.fillMaxSize().background(Clear.colors.background))
            else -> PermissionPrompt(stage, close, onAllow = { launcher.launch(Manifest.permission.CAMERA) }, onSettings = {
                try {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
                } catch (e: Exception) { /* no settings screen to open */ }
            })
        }
    }
}

@Composable
private fun Problem(text: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Clear.colors.background).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(ClearSpacing.xxl)) {
        IconButton48(ClearIcons.Close, stringResource(R.string.action_close), onClose, role = IconRole.Primary)
        Spacer(Modifier.height(ClearSpacing.xxl))
        ClearText(text, style = Clear.type.body)
    }
}

@Composable
private fun PermissionPrompt(stage: PermissionStage, onClose: () -> Unit, onAllow: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Clear.colors.background).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(ClearSpacing.l)) {
        IconButton48(ClearIcons.Close, stringResource(R.string.action_close), onClose, role = IconRole.Primary)
        Column(Modifier.fillMaxWidth().padding(ClearSpacing.s), verticalArrangement = Arrangement.spacedBy(ClearSpacing.m), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(ClearSpacing.xxl))
            if (stage == PermissionStage.DeniedForGood) {
                ClearText(stringResource(R.string.permission_camera_denied), textAlign = TextAlign.Center)
            } else {
                ClearText(stringResource(R.string.permission_camera_title), style = Clear.type.title, textAlign = TextAlign.Center)
                ClearText(
                    stringResource(R.string.permission_camera_message, stringResource(R.string.app_name)),
                    role = TextRole.Secondary, textAlign = TextAlign.Center,
                )
                PrimaryButton(stringResource(R.string.action_allow_camera), onAllow, Modifier.fillMaxWidth())
            }
            SecondaryButton(stringResource(R.string.action_open_settings), onSettings, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CameraContent(activity: ComponentActivity, vm: CameraViewModel, onDone: () -> Unit, onOpenEdit: (String) -> Unit, onClose: () -> Unit) {
    val binding = remember { CameraBinding(activity, vm) }
    DisposableEffect(binding) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) { Lifecycle.Event.ON_START -> binding.start(); Lifecycle.Event.ON_STOP -> binding.stop(); else -> {} }
        }
        activity.lifecycle.addObserver(observer) // replays the current state, so this also starts a screen that is already visible
        onDispose { activity.lifecycle.removeObserver(observer); binding.release() }
    }
    LaunchedEffect(vm.detectorReady) { if (vm.detectorReady) binding.bindIfNeeded() }
    // White status bar icons over the camera, whatever the theme; restored when the screen leaves.
    DisposableEffect(Unit) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        val before = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = false
        onDispose { controller.isAppearanceLightStatusBars = before }
    }
    LaunchedEffect(Unit) { vm.refreshThumbnail() } // runs again each time the camera comes back from Edit
    val ui = vm.ui
    val openLatest = { thumbnailEditRoute(vm.doneTarget(), ui.capturing, ui.retake)?.let(onOpenEdit); Unit }
    LaunchedEffect(ui.messageId) { messageMs(ui.prompt)?.let { delay(it); vm.clearMessage(ui.messageId) } }

    AndroidView(
        // Pinch zooms; one finger does nothing here (no taps or drags exist on the preview).
        modifier = Modifier.fillMaxSize().pointerInput(binding) {
            detectTransformGestures { _, _, zoomChange, _ -> if (zoomChange != 1f) binding.setZoom(vm.zoom * zoomChange) }
        },
        factory = { context ->
            PreviewView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                scaleType = PreviewView.ScaleType.FILL_CENTER
                keepScreenOn = true // only while this view is on screen
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = binding.bindIfNeeded()
                    override fun onViewDetachedFromWindow(v: View) {}
                })
                binding.attach(this)
            }
        },
    )
    OutlineLayer(vm)
    BlinkLayer(vm)

    // Layout follows the available size, not the display rotation (split screen, foldables).
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val top: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.padding(start = 12.dp, end = 12.dp, top = ClearSpacing.s), verticalArrangement = Arrangement.spacedBy(ClearSpacing.m)) {
                TopControls(vm, ui, binding, onClose)
                val text = if (vm.cameraProblem) stringResource(R.string.camera_error_start) else promptText(ui.prompt)
                if (text != null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    StatusPill(text, icon = if (ui.prompt == CameraPrompt.ScanBack) ClearIcons.Rotate else null)
                }
            }
        }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                // Top controls stay in the camera area, to the left of the panel.
                top(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)))
                SidePanel(vm, ui, binding, onDone, openLatest)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                top(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
                Spacer(Modifier.weight(1f))
                BottomBar(vm, ui, binding, onDone, openLatest)
            }
        }
        vm.reveal?.let { RevealLayer(vm, it) }
    }
}

@Composable
private fun promptText(p: CameraPrompt): String? = when (p) {
    CameraPrompt.None -> null
    CameraPrompt.FindPage -> stringResource(R.string.camera_prompt_find_page)
    CameraPrompt.RetakePage -> stringResource(R.string.camera_prompt_retake_page)
    CameraPrompt.ScanBack -> stringResource(R.string.camera_prompt_scan_back)
    CameraPrompt.CardSaved -> stringResource(R.string.camera_card_saved)
    is CameraPrompt.HoldSteady -> stringResource(R.string.camera_prompt_hold_steady)
    CameraPrompt.MoveBack -> stringResource(R.string.camera_prompt_move_back)
    CameraPrompt.Saving -> stringResource(R.string.camera_prompt_saving)
    is CameraPrompt.Saved -> stringResource(R.string.camera_page_saved, p.pageNumber)
    CameraPrompt.EdgesNotFound -> stringResource(R.string.camera_edges_not_found)
    CameraPrompt.StorageFull -> stringResource(R.string.camera_error_storage_full)
    CameraPrompt.SaveFailed -> stringResource(R.string.camera_error_save_failed)
    CameraPrompt.PhotoFailed -> stringResource(R.string.camera_error_photo_failed)
}

@Composable
private fun OnCamera(content: @Composable () -> Unit) =
    Box(Modifier.clip(CircleShape).background(Clear.colors.statusPill)) { content() }

@Composable
private fun TopControls(vm: CameraViewModel, ui: CameraUi, binding: CameraBinding, onClose: () -> Unit) {
    val left: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(ClearSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            OnCamera { IconButton48(ClearIcons.Close, stringResource(R.string.action_close), onClose, role = IconRole.Primary) }
            if (vm.hasFlash) OnCamera {
                val on = vm.torchOn
                IconButton48(
                    if (on) ClearIcons.FlashOn else ClearIcons.FlashOff,
                    stringResource(if (on) R.string.camera_flash_on else R.string.camera_flash_off),
                    { binding.setTorch(!on) }, role = if (on) IconRole.Accent else IconRole.Primary,
                )
            }
        }
    }
    val mode: @Composable () -> Unit = {
        SegmentedControl(
            listOf(stringResource(R.string.camera_capture_auto), stringResource(R.string.camera_capture_manual)),
            if (ui.auto) 0 else 1, { vm.setAuto(it == 0) }, onCamera = true,
        )
    }
    if (LocalDensity.current.fontScale > 1.5f) { // very large text: the controls go on two rows instead of overlapping
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ClearSpacing.xs), horizontalAlignment = Alignment.End) {
            Box(Modifier.fillMaxWidth()) { left() }
            mode()
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { left(); mode() }
    }
}

/** Document / ID card, announced as a selectable group by the control itself. */
@Composable
private fun ModeSwitch(vm: CameraViewModel, ui: CameraUi) {
    SegmentedControl(
        listOf(stringResource(R.string.camera_mode_document), stringResource(R.string.camera_mode_id_card)),
        if (ui.cardMode) 1 else 0, { vm.setCardMode(it == 1) }, // grey track, not the accent (mockup .seg.md)
    )
}

@Composable
private fun BottomBar(vm: CameraViewModel, ui: CameraUi, binding: CameraBinding, onDone: () -> Unit, onThumbnail: () -> Unit) {
    val c = Clear.colors
    Column(Modifier.fillMaxWidth().clip(ClearShapes.Sheet).background(c.sheet), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ui.showModeSwitch) Box(Modifier.padding(top = ClearSpacing.m)) { ModeSwitch(vm, ui) }
        ZoomPill(vm, binding)
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(start = ClearSpacing.xl, end = ClearSpacing.xl, top = ClearSpacing.l, bottom = ClearSpacing.l),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ui.retake) Spacer(Modifier.size(48.dp)) else PageThumbnail(vm, ui, onThumbnail) // retake: one photo, no page count or Done
            Shutter(ui, vm.cameraReady, onClick = vm::onShutter)
            if (ui.retake) Spacer(Modifier.size(48.dp))
            else PrimaryButton(stringResource(R.string.action_done), onDone, Modifier.defaultMinSize(minWidth = 80.dp), enabled = ui.canFinish)
        }
    }
}

/** Landscape: the same buttons in a full-height panel on the right edge. Thumbnail above the shutter, Done below it. */
@Composable
private fun SidePanel(vm: CameraViewModel, ui: CameraUi, binding: CameraBinding, onDone: () -> Unit, onThumbnail: () -> Unit) {
    Box(Modifier.fillMaxHeight().clip(ClearShapes.SheetEnd).background(Clear.colors.sheet)) {
        Column(
            Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                .padding(horizontal = ClearSpacing.l, vertical = ClearSpacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (ui.showModeSwitch) ModeSwitch(vm, ui)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { if (!ui.retake) PageThumbnail(vm, ui, onThumbnail) }
            ZoomPill(vm, binding)
            Shutter(ui, vm.cameraReady, onClick = vm::onShutter)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (!ui.retake) PrimaryButton(stringResource(R.string.action_done), onDone, Modifier.defaultMinSize(minWidth = 80.dp), enabled = ui.canFinish)
            }
        }
    }
}

/** The current zoom ("1×", "1.6×" while pinching). Tapping it switches 1× and 2×, for people who cannot pinch. Hidden when the camera cannot zoom. */
@Composable
private fun ZoomPill(vm: CameraViewModel, binding: CameraBinding) {
    if (!canZoom(vm.maxZoom)) return
    val label = stringResource(R.string.camera_zoom)
    val state = stringResource(R.string.camera_zoom_state, zoomNumber(vm.zoom))
    val action = stringResource(R.string.camera_zoom_switch)
    Box(
        Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = action) { binding.setZoom(toggleZoom(vm.zoom, vm.maxZoom)) }
            .semantics { contentDescription = label; stateDescription = state },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 32.dp).clip(CircleShape).background(Clear.colors.segmentBackground).padding(horizontal = ClearSpacing.m), contentAlignment = Alignment.Center) {
            ClearText(formatZoom(vm.zoom), style = Clear.type.footnote.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/** Newest page with the page count. Tapping it opens Edit on that page (see [thumbnailEditRoute]). */
@Composable
private fun PageThumbnail(vm: CameraViewModel, ui: CameraUi, onClick: () -> Unit) {
    val c = Clear.colors
    val count = if (ui.pageCount > 0) stringResource(R.string.camera_pages_count, ui.pageCount) else null // the card check is announced by the pill
    val label = stringResource(R.string.camera_edit_latest)
    Box(
        Modifier.size(48.dp).onGloballyPositioned { vm.thumbBounds = it.boundsInRoot() }.let {
            if (count != null) it.clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label; stateDescription = count } else it
        },
    ) {
        Box(Modifier.size(48.dp).clip(ClearShapes.Thumb).background(Color.White).border(1.dp, c.edge, ClearShapes.Thumb)) {
            vm.thumbnail?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (vm.thumbnailLoading) LoadingRing(Modifier.align(Alignment.Center), 20.dp, backdrop = vm.thumbnail != null)
        }
        if (ui.cardSaved) {
            Box(Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp).size(18.dp).clip(CircleShape).background(c.accentFill).border(2.dp, c.sheet, CircleShape), contentAlignment = Alignment.Center) {
                ClearIcon(ClearIcons.Check, null, Modifier.size(12.dp), IconRole.OnAccent)
            }
        } else if (ui.pageCount > 0) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp).defaultMinSize(18.dp, 18.dp).clip(CircleShape).background(c.accentFill)
                    .border(2.dp, c.sheet, CircleShape).padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) { ClearText(ui.pageCount.toString(), style = Clear.type.caption.copy(fontWeight = FontWeight.Bold), role = TextRole.OnAccent, maxLines = 1) }
        }
    }
}

/** 72 dp round button. While auto-capture steadies, the ring fills up (with "Hold steady" in the pill as the words). */
@Composable
private fun Shutter(ui: CameraUi, cameraReady: Boolean, onClick: () -> Unit) {
    val ring = Clear.colors.icon(IconRole.Accent)
    val progress = (ui.prompt as? CameraPrompt.HoldSteady)?.progress
    val enabled = ui.shutterEnabled && cameraReady
    val source = remember { MutableInteractionSource() }
    val pressed = source.collectIsPressedAsState().value
    val label = stringResource(R.string.camera_take_photo)
    Box(
        Modifier.size(72.dp).alpha(if (!enabled) 0.4f else if (pressed) 0.78f else 1f).clip(CircleShape)
            .clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(ring, 0f, 360f, false, Offset(inset, inset), arcSize, alpha = if (progress != null) 0.3f else 1f, style = Stroke(stroke))
            if (progress != null) drawArc(ring, -90f, 360f * progress, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawCircle(Color.White, 27.dp.toPx())
        }
    }
}

/** A white flash over the preview at the shutter: 60% to 0 in 150 ms. */
@Composable
private fun BlinkLayer(vm: CameraViewModel) {
    val alpha = remember { Animatable(0f) }
    val seen = remember { vm.blinks } // a count from before this screen was composed is not a new photo
    LaunchedEffect(vm.blinks) {
        if (!shouldBlink(seen, vm.blinks)) return@LaunchedEffect
        alpha.snapTo(0.6f)
        alpha.animateTo(0f, tween(BLINK_MS, easing = LinearEasing))
    }
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}.drawBehind { drawRect(Color.White, alpha = alpha.value) })
}

/**
 * The saved page over the preview, in 80% of its width and 70% of its height. Full: a bar sweeps down (filtered above it,
 * original below), then the page shrinks into the thumbnail. Quick: only the shrink. Takes no touches and is hidden from screen readers.
 */
@Composable
private fun RevealLayer(vm: CameraViewModel, reveal: Reveal) {
    val accent = Clear.colors.accentFill
    val sweep = remember(reveal.id) { Animatable(if (reveal.kind == RevealKind.Full) 0f else 1f) }
    val shrink = remember(reveal.id) { Animatable(0f) }
    LaunchedEffect(reveal.id) {
        if (reveal.kind == RevealKind.Full) sweep.animateTo(1f, tween(SWEEP_MS, easing = LinearEasing))
        shrink.animateTo(1f, tween(SHRINK_MS))
        vm.endReveal(reveal.id)
    }
    BoxWithConstraints(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val aspect = reveal.filtered.width.toFloat() / reveal.filtered.height
        val pageW = minOf(w * 0.8f, h * 0.7f * aspect)
        val pageH = pageW / aspect
        val target = vm.thumbBounds ?: Rect(w / 2, h / 2, w / 2, h / 2)
        val end = minOf(target.width / pageW, target.height / pageH)
        val density = LocalDensity.current
        Box(
            Modifier.align(Alignment.Center).size(with(density) { pageW.toDp() }, with(density) { pageH.toDp() })
                .graphicsLayer {
                    val p = shrink.value
                    translationX = (target.center.x - w / 2) * p
                    translationY = (target.center.y - h / 2) * p
                    scaleX = 1f + (end - 1f) * p; scaleY = scaleX
                }
                .background(Color.White),
        ) {
            reveal.original?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            Image(
                reveal.filtered, null,
                Modifier.fillMaxSize().drawWithContent { clipRect(bottom = size.height * sweep.value) { this@drawWithContent.drawContent() } },
                contentScale = ContentScale.FillBounds,
            )
            Canvas(Modifier.fillMaxSize()) {
                if (reveal.kind == RevealKind.Full && sweep.value < 1f) drawRect(accent, Offset(0f, size.height * sweep.value), Size(size.width, 3.dp.toPx()))
            }
        }
    }
}

/** Only this layer reads the outline and its animation, so a frame of the animation redraws just the Canvas. */
@Composable
private fun OutlineLayer(vm: CameraViewModel) {
    val current = vm.outline
    // A newer outline, or leaving, cancels a running animation. With Android's animation scale at 0 it jumps to the end.
    LaunchedEffect(current) { current?.progress?.animateTo(1f, tween(OUTLINE_MOVE_MS, easing = LinearEasing)) }
    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val o = vm.outline ?: return@Canvas
        val w = size.width.roundToInt()
        val h = size.height.roundToInt()
        if (w < 1 || h < 1) return@Canvas
        val p = o.progress?.value ?: 1f
        val q = if (p < 1f && w == o.space.viewWidth && h == o.space.viewHeight) {
            lerpQuad(o.from, o.to, p.toDouble())
        } else { // finished, or the view changed size since the result: draw this result where it belongs now
            val g = o.geometry
            mapQuadToView(o.source, g.width, g.height, g.rotationDegrees, w, h)
        }
        val pts = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft).map { Offset(it.x.toFloat(), it.y.toFloat()) }
        path.rewind()
        path.moveTo(pts[0].x, pts[0].y)
        for (i in 1..3) path.lineTo(pts[i].x, pts[i].y)
        path.close()
        drawPath(path, Color(0x242F6FE0)) // mockup: translucent fill, white edge, blue corner dots with a white ring
        drawPath(path, Color.White, style = Stroke(2.5.dp.toPx()))
        for (pt in pts) {
            drawCircle(Color(0xFF2F6FE0), 5.5.dp.toPx(), pt)
            drawCircle(Color.White, 5.5.dp.toPx(), pt, style = Stroke(2.5.dp.toPx()))
        }
    }
}
