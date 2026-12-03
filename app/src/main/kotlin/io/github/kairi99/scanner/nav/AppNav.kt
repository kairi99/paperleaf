// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.nav

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewmodel.initializer
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.edit.CornersScreen
import io.github.kairi99.scanner.edit.CornersViewModel
import io.github.kairi99.scanner.edit.EditScreen
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.edit.EditViewModel
import io.github.kairi99.scanner.edit.PagesScreen
import io.github.kairi99.scanner.edit.PagesViewModel
import io.github.kairi99.scanner.camera.CameraMode
import io.github.kairi99.scanner.camera.CameraScreen
import io.github.kairi99.scanner.document.DocumentScreen
import io.github.kairi99.scanner.document.DocumentViewModel
import io.github.kairi99.scanner.export.ExportRunner
import io.github.kairi99.scanner.export.ExportSheet
import io.github.kairi99.scanner.export.ExportViewModel
import io.github.kairi99.scanner.export.PdfBoxSink
import io.github.kairi99.scanner.export.RendererExportSource
import io.github.kairi99.scanner.export.ResolverDocuments
import io.github.kairi99.scanner.word.CheckWordScreen
import io.github.kairi99.scanner.word.WordPageBuilder
import io.github.kairi99.scanner.export.renderWordImage
import io.github.kairi99.scanner.export.signaturePngs
import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.collectAsState
import io.github.kairi99.scanner.word.CheckWordViewModel
import io.github.kairi99.scanner.word.cardSideBoxes
import io.github.kairi99.scanner.text.CopyTextScreen
import io.github.kairi99.scanner.text.CopyTextViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.imaging.render.cardPageLayout
import io.github.kairi99.scanner.imaging.render.paperSizeForRegion
import io.github.kairi99.scanner.home.HomeScreen
import io.github.kairi99.scanner.home.HomeViewModel
import io.github.kairi99.scanner.settings.LicencesScreen
import io.github.kairi99.scanner.settings.SettingsScreen
import io.github.kairi99.scanner.signature.SignPlaceScreen
import io.github.kairi99.scanner.signature.SignPlaceViewModel
import io.github.kairi99.scanner.signature.SignaturePadScreen
import io.github.kairi99.scanner.signature.SignaturePadViewModel
import io.github.kairi99.scanner.signature.SignaturesScreen
import io.github.kairi99.scanner.signature.SignaturesViewModel

/**
 * Home is the start; the camera is on top of it, and Edit replaces the camera after Done (the camera's thumbnail opens Edit on top of the camera instead). Done, Close and system Back all end the camera entry, which clears
 * its view model, so each Scan starts a new session. Back on Home leaves the app.
 */
@Composable
fun AppNav() {
    val nav = rememberNavController()
    val app = LocalContext.current.applicationContext as PaperleafApp
    val leaveCamera = { if (shouldLeaveCamera(nav.currentDestination?.route)) nav.popBackStack() } // back to whoever opened it
    NavHost(nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val vm = viewModel<HomeViewModel>(factory = viewModelFactory { initializer { HomeViewModel(app) } })
            // launchSingleTop: a double tap on Scan opens one camera
            HomeScreen(
                vm, onScan = { nav.navigate(Routes.cameraNew()) { launchSingleTop = true } },
                onOpen = { id -> nav.navigate(Routes.document(id)) { launchSingleTop = true } },
                onImported = { doc, page -> nav.navigate(Routes.edit(doc, page)) { launchSingleTop = true } },
                onSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                app.theme.choice, app::setTheme, app.autoCaptureSetting, app.ocrLanguages,
                onSignatures = { nav.navigate(Routes.SIGNATURES) { launchSingleTop = true } },
                onLicences = { nav.navigate(Routes.LICENCES) { launchSingleTop = true } },
                onBack = { if (shouldLeaveSettings(nav.currentDestination?.route)) nav.popBackStack() },
            )
        }
        composable(Routes.SIGNATURES) {
            val vm = viewModel<SignaturesViewModel>(factory = viewModelFactory { initializer { SignaturesViewModel(app.signatures, app.store, app.storeScope) } })
            SignaturesScreen(
                vm, onAdd = { nav.navigate(Routes.SIGNATURE_DRAW) { launchSingleTop = true } },
                onBack = { if (shouldLeaveSignatures(nav.currentDestination?.route)) nav.popBackStack() },
            )
        }
        composable(Routes.SIGNATURE_DRAW) {
            val vm = viewModel<SignaturePadViewModel>(factory = viewModelFactory { initializer { SignaturePadViewModel(app.signatures, app.storeScope) } })
            val leave = { if (shouldLeaveSignatureDraw(nav.currentDestination?.route)) nav.popBackStack() }
            SignaturePadScreen(vm, onDone = { leave() }, onBack = { leave() })
        }
        composable(Routes.SIGN, arguments = listOf(navArgument(Routes.ARG_DOC) { type = NavType.StringType }, navArgument(Routes.ARG_PAGE) { type = NavType.StringType })) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            val pageId = entry.arguments?.getString(Routes.ARG_PAGE).orEmpty()
            val vm = viewModel<SignPlaceViewModel>(factory = viewModelFactory { initializer { SignPlaceViewModel(app, docId, pageId) } })
            SignPlaceScreen(
                vm, onDraw = { nav.navigate(Routes.SIGNATURE_DRAW) { launchSingleTop = true } },
                onLeave = { if (shouldLeaveSign(nav.currentDestination?.route)) nav.popBackStack() },
            )
        }
        composable(Routes.LICENCES) {
            LicencesScreen(onBack = { if (shouldLeaveLicences(nav.currentDestination?.route)) nav.popBackStack() })
        }
        composable(
            Routes.CAMERA,
            arguments = listOf(
                navArgument(Routes.ARG_DOC) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(Routes.ARG_MODE) { type = NavType.StringType; defaultValue = "new" },
                navArgument(Routes.ARG_PAGE) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(Routes.ARG_SIDE) { type = NavType.StringType; defaultValue = "front" },
            ),
        ) { entry ->
            val a = entry.arguments
            val docId = a?.getString(Routes.ARG_DOC)
            val pageId = a?.getString(Routes.ARG_PAGE)
            val mode = when {
                a?.getString(Routes.ARG_MODE) == "add" && docId != null -> CameraMode.Add(docId)
                a?.getString(Routes.ARG_MODE) == "retake" && docId != null && pageId != null ->
                    CameraMode.Retake(docId, pageId, if (a.getString(Routes.ARG_SIDE) == "back") CardSide.BACK else CardSide.FRONT)
                else -> CameraMode.New
            }
            CameraScreen(
                mode,
                // The camera leaves the back stack, so Back from Edit goes to Home.
                onDone = { docId, pageId ->
                    if (shouldLeaveCamera(nav.currentDestination?.route)) {
                        nav.navigate(Routes.cameraDone(docId, pageId)) { popUpTo(Routes.CAMERA) { inclusive = true } }
                    }
                },
                // The camera stays in the back stack, so Back from Edit returns to it.
                onOpenEdit = { route -> if (shouldLeaveCamera(nav.currentDestination?.route)) nav.navigate(route) { launchSingleTop = true } },
                onClose = { leaveCamera() },
            )
        }
        composable(
            Routes.EDIT,
            arguments = listOf(navArgument(Routes.ARG_DOC) { type = NavType.StringType }, navArgument(Routes.ARG_PAGE) { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            val pageId = entry.arguments?.getString(Routes.ARG_PAGE)
            // Belongs to this entry, so each Edit visit starts fresh and rotation keeps its state.
            val vm = viewModel<EditViewModel>(factory = viewModelFactory { initializer { EditViewModel(app, docId, pageId) } })
            var export by rememberSaveable { mutableStateOf(false) }
            if (export) ExportHost(app, docId, entry.savedStateHandle, { nav.navigate(Routes.word(docId, it)) { launchSingleTop = true } }) { export = false }
            EditScreen(
                vm, onBack = { if (shouldLeaveEdit(nav.currentDestination?.route)) nav.popBackStack() }, onExport = { export = true },
                onCrop = { page, side -> nav.navigate(Routes.corners(docId, page, side)) { launchSingleTop = true } },
                onRetake = { page, side -> nav.navigate(Routes.cameraRetake(docId, page, side)) { launchSingleTop = true } },
                onReorder = { nav.navigate(Routes.pages(docId)) { launchSingleTop = true } },
                onSign = { page -> nav.navigate(Routes.sign(docId, page)) { launchSingleTop = true } },
            )
        }
        composable(Routes.DOCUMENT, arguments = listOf(navArgument(Routes.ARG_DOC) { type = NavType.StringType })) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            val vm = viewModel<DocumentViewModel>(factory = viewModelFactory { initializer { DocumentViewModel(app.store, docId, app.storeScope) } })
            var export by rememberSaveable { mutableStateOf(false) }
            if (export) ExportHost(app, docId, entry.savedStateHandle, { nav.navigate(Routes.word(docId, it)) { launchSingleTop = true } }) { export = false }
            DocumentScreen(
                vm, preview = { page, px -> app.renderer.preview(docId, page, px) },
                onBack = { if (shouldLeaveDocument(nav.currentDestination?.route)) nav.popBackStack() }, onExport = { export = true },
                onOpenPage = { page -> nav.navigate(Routes.edit(docId, page)) { launchSingleTop = true } },
                onAdd = { nav.navigate(Routes.cameraAdd(docId)) { launchSingleTop = true } },
                onCopyText = { nav.navigate(Routes.text(docId)) { launchSingleTop = true } },
                onDeleted = { if (shouldLeaveDocument(nav.currentDestination?.route)) nav.navigate(Routes.HOME) { popUpTo(Routes.HOME); launchSingleTop = true } },
            )
        }
        composable(Routes.TEXT, arguments = listOf(navArgument(Routes.ARG_DOC) { type = NavType.StringType })) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            // Belongs to this entry: leaving clears it, which cancels the reading.
            val vm = viewModel<CopyTextViewModel>(factory = viewModelFactory {
                initializer {
                    CopyTextViewModel(
                        { withContext(Dispatchers.IO) { app.store.get(docId).pages } }, { page -> app.ocr.recognise(docId, page) },
                        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                    )
                }
            })
            CopyTextScreen(vm, app.ocrLanguages, onBack = { if (shouldLeaveText(nav.currentDestination?.route)) nav.popBackStack() })
        }
        composable(
            Routes.WORD,
            arguments = listOf(navArgument(Routes.ARG_DOC) { type = NavType.StringType }, navArgument(Routes.ARG_ACTION) { type = NavType.StringType; defaultValue = "save" }),
        ) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            val action = if (entry.arguments?.getString(Routes.ARG_ACTION) == "share") WordAction.SHARE else WordAction.SAVE
            // Belongs to this entry: leaving clears it, which cancels layout and OCR.
            val vm = viewModel<CheckWordViewModel>(factory = viewModelFactory {
                initializer {
                    CheckWordViewModel(
                        { withContext(Dispatchers.IO) { app.store.get(docId).pages } }, { page -> app.ocr.recognise(docId, page) },
                        { page -> app.layoutDetector.detect(app.renderer.preview(docId, page, 1600, PageFilter.ORIGINAL, withSignatures = false)) },
                        { id, areas -> app.storeScope.launch { app.store.setWordAreas(docId, id, areas) } },
                        { id, i, asText -> app.storeScope.launch { app.store.setAreaChoice(docId, id, i, asText) } },
                        { page -> cardSideBoxes(cardPageLayout(paperSizeForRegion(app.paperCountry())), page.back != null) },
                        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                    )
                }
            })
            CheckWordScreen(
                vm, docId, action, preview = { page, px -> app.renderer.preview(docId, page, px) },
                // Back to Export (its entry kept the sheet's state), which then saves or shares.
                onCreate = { _, a ->
                    if (shouldLeaveWord(nav.currentDestination?.route)) {
                        nav.previousBackStackEntry?.savedStateHandle?.set(Routes.RESULT_WORD, a.name)
                        nav.popBackStack()
                    }
                },
                onBack = { if (shouldLeaveWord(nav.currentDestination?.route)) nav.popBackStack() },
            )
        }
        composable(Routes.PAGES, arguments = listOf(navArgument(Routes.ARG_DOC) { type = NavType.StringType })) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            val vm = viewModel<PagesViewModel>(factory = viewModelFactory {
                initializer { PagesViewModel(app.store, docId, app.storeScope, { ms, block -> Handler(Looper.getMainLooper()).let { h -> val r = Runnable(block); h.postDelayed(r, ms); { h.removeCallbacks(r) } } }) }
            })
            PagesScreen(
                vm, preview = { page, px -> app.renderer.preview(docId, page, px) },
                onBack = { if (shouldLeavePages(nav.currentDestination?.route)) nav.popBackStack() },
                onAdd = { nav.navigate(Routes.cameraAdd(docId)) { launchSingleTop = true } },
                onScanDeleted = { if (shouldLeavePages(nav.currentDestination?.route)) nav.navigate(Routes.HOME) { popUpTo(Routes.HOME); launchSingleTop = true } },
            )
        }
        composable(
            Routes.CORNERS,
            arguments = listOf(
                navArgument(Routes.ARG_DOC) { type = NavType.StringType }, navArgument(Routes.ARG_PAGE) { type = NavType.StringType },
                navArgument(Routes.ARG_SIDE) { type = NavType.StringType; defaultValue = "front" },
            ),
        ) { entry ->
            val docId = entry.arguments?.getString(Routes.ARG_DOC).orEmpty()
            val pageId = entry.arguments?.getString(Routes.ARG_PAGE).orEmpty()
            val side = if (entry.arguments?.getString(Routes.ARG_SIDE) == "back") CardSide.BACK else CardSide.FRONT
            val vm = viewModel<CornersViewModel>(factory = viewModelFactory { initializer { CornersViewModel(app, docId, pageId, side) } })
            CornersScreen(vm, onBack = { if (shouldLeaveCorners(nav.currentDestination?.route)) nav.popBackStack() })
        }
    }
}

/** The Export sheet for one scan. Its state belongs to the screen it is shown from, so it survives rotation and starts fresh after closing. */
@Composable
private fun ExportHost(app: PaperleafApp, docId: String, handle: SavedStateHandle, onWord: (WordAction) -> Unit, onDismiss: () -> Unit) {
    val checked by handle.getStateFlow<String?>(Routes.RESULT_WORD, null).collectAsState()
    val vm = viewModel<ExportViewModel>(key = "export-$docId", factory = viewModelFactory {
        initializer {
            ExportViewModel(
                ExportRunner(
                    RendererExportSource(app.renderer, app.ocr, docId, app::paperCountry, wordPageBuilder(app, docId), { app.watermarkTypeface }), app.exportFiles::newSession,
                    { dir -> PdfBoxSink(dir) }, ResolverDocuments(app.contentResolver), Dispatchers.IO,
                ),
                { withContext(Dispatchers.IO) { app.store.get(docId) } },
                CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            )
        }
    })
    ExportSheet(
        vm, app.watermarkSettings, app.watermarkTypeface,
        loadPreview = { withContext(Dispatchers.IO) { app.store.get(docId) }.pages.firstOrNull()?.let { app.renderer.preview(docId, it, 480) } },
        onWord = onWord, wordChecked = WordAction.entries.firstOrNull { it.name == checked }, onWordHandled = { handle[Routes.RESULT_WORD] = null },
        onDismiss = onDismiss,
    )
}

/** Pages of a Word file: the same OCR and layout as Check Word file, so saved choices are reused and missing ones found. */
private fun wordPageBuilder(app: PaperleafApp, docId: String) = WordPageBuilder(
    recognise = { page -> app.ocr.recognise(docId, page) },
    detect = { page -> app.layoutDetector.detect(app.renderer.preview(docId, page, 1600, PageFilter.ORIGINAL, withSignatures = false)) },
    saveAreas = { page, areas -> withContext(Dispatchers.IO) { app.store.setWordAreas(docId, page.id, areas) } },
    render = { page -> renderWordImage(app.renderer, docId, page, app.paperCountry()) },
    sideBoxes = { page -> cardSideBoxes(cardPageLayout(paperSizeForRegion(app.paperCountry())), page.back != null) },
    signatures = { page, w, h -> if (page.signatures.isEmpty()) emptyList() else signaturePngs(page, app.signatures.list(), w, h) },
)
