// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner

import android.app.Application
import android.app.UiModeManager
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import io.github.kairi99.scanner.camera.AUTO_CAPTURE_KEY
import io.github.kairi99.scanner.camera.AUTO_CAPTURE_DEFAULT
import io.github.kairi99.scanner.camera.AutoCaptureSetting
import io.github.kairi99.scanner.camera.MANUAL_DEFAULT_MIGRATED_KEY
import io.github.kairi99.scanner.camera.migrateManualDefault
import io.github.kairi99.scanner.capture.CapturePipeline
import io.github.kairi99.scanner.capture.JpegPageDetector
import io.github.kairi99.scanner.detection.DocumentDetector
import io.github.kairi99.scanner.export.WatermarkSettings
import io.github.kairi99.scanner.export.interSemibold
import io.github.kairi99.scanner.importing.ImportController
import io.github.kairi99.scanner.locale.withAppLanguage
import io.github.kairi99.scanner.imaging.render.paperSizeForRegion
import io.github.kairi99.scanner.ocr.OCR_LANGS_KEY
import io.github.kairi99.scanner.ocr.OcrLanguageSetting
import io.github.kairi99.scanner.ocr.OcrService
import io.github.kairi99.scanner.ocr.PageOcrImages
import io.github.kairi99.scanner.ocr.TessEngine
import io.github.kairi99.scanner.ocr.installBundledTessdata
import io.github.kairi99.scanner.render.PageRenderer
import io.github.kairi99.scanner.settings.ThemeChoice
import io.github.kairi99.scanner.settings.ThemeSetting
import io.github.kairi99.scanner.settings.ThemeStore
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.defaultDocumentName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * The app's shared objects, each made once on first use. The detector loads a model, so ask for [detector] off the
 * main thread (the camera screen does) before anything needs it on the main thread. There is exactly one
 * [DocumentStore] and one [DocumentDetector]; the detector lives as long as the process and is never closed.
 */
class PaperleafApp : Application() {
    val settings: SharedPreferences by lazy { getSharedPreferences("paperleaf_settings", MODE_PRIVATE) }

    /** The Auto/Manual choice, stored under [AUTO_CAPTURE_KEY]. Manual is the default ([AUTO_CAPTURE_DEFAULT]). */
    val autoCaptureSetting = object : AutoCaptureSetting {
        override fun get() = settings.getBoolean(AUTO_CAPTURE_KEY, AUTO_CAPTURE_DEFAULT)
        override fun set(auto: Boolean) = settings.edit { putBoolean(AUTO_CAPTURE_KEY, auto) }
    }

    /** The Light/Dark/System choice, observed by the theme so every screen changes at once. Use [setTheme] to change it. */
    private val prefStore = object : ThemeStore {
        override fun getString(key: String) = settings.getString(key, null)
        override fun putString(key: String, value: String) = settings.edit { putString(key, value) }
    }
    val theme by lazy { ThemeSetting(prefStore) }

    /** The text recognition languages ("eng", "spa" or "eng+spa"), stored under [OCR_LANGS_KEY]. */
    val ocrLanguages by lazy { OcrLanguageSetting(prefStore) }

    fun setTheme(choice: ThemeChoice) {
        theme.choice = choice
        applyNightMode(choice)
    }

    // Android 12+ only: also sets the app's night mode, which is remembered, so the next launch screen matches. Older Android: nothing.
    private fun applyNightMode(choice: ThemeChoice) {
        if (Build.VERSION.SDK_INT < 31) return
        getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
            when (choice) {
                ThemeChoice.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                ThemeChoice.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeChoice.DARK -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    // The same language choice the activities make in attachBaseContext, worked out when a name is needed.
    private fun newDocumentName(now: Long) =
        defaultDocumentName(now, withAppLanguage(this).resources.configuration.locales[0], ZoneId.systemDefault())

    /** Drawn signatures, in `filesDir/signatures` (private, never backed up or exported). */
    val signatures: io.github.kairi99.scanner.signature.SignatureStore by lazy { io.github.kairi99.scanner.signature.SignatureStore(java.io.File(filesDir, "signatures")) }
    val store: DocumentStore by lazy { DocumentStore(filesDir, System::currentTimeMillis, defaultName = ::newDocumentName) }
    val detector: DocumentDetector by lazy { DocumentDetector(this) }
    /** The one layout model for Word export: loads on first use (off the main thread), one job at a time. */
    private val layoutLazy = lazy { io.github.kairi99.scanner.word.LayoutDetector(this) }
    val layoutDetector: io.github.kairi99.scanner.word.LayoutDetector by layoutLazy
    val jpegPageDetector: JpegPageDetector by lazy { JpegPageDetector(detector) }
    val pipeline: CapturePipeline by lazy {
        CapturePipeline(store, Dispatchers.IO, ::newDocumentName, { bytes, rotation -> jpegPageDetector.detect(bytes, rotation) })
    }

    // The paper region for ID cards: the app language's country (often empty, as "es" has none), else the phone's first.
    fun paperCountry(): String {
        fun first(l: android.os.LocaleList) = if (l.isEmpty) "" else l[0].country
        return first(withAppLanguage(this).resources.configuration.locales)
            .ifEmpty { first(android.content.res.Resources.getSystem().configuration.locales) }
    }

    /** The one renderer: thumbnails, Pages, Edit and Document all use it (at most 2 renders at a time). */
    val renderer: PageRenderer by lazy { PageRenderer(store, cacheDir, country = ::paperCountry, watermarkTypeface = { watermarkTypeface }, savedSignatures = { signatures.list() }) }

    /** Inter semibold, the app's font, for watermarks. */
    val watermarkTypeface: android.graphics.Typeface by lazy { interSemibold(this) }

    /** Temporary export folders (also shared through the FileProvider). */
    val exportFiles by lazy { io.github.kairi99.scanner.export.ExportFiles(cacheDir) }

    /** The remembered watermark text, position and strength (never on/off). */
    val watermarkSettings by lazy { WatermarkSettings(prefStore) }

    /** The one text reader: one Tesseract job at a time, on Default threads. Needs the bundled tessdata copied out of the APK once. */
    private val ocrLazy = lazy {
        val dataRoot by lazy { installBundledTessdata(assets, noBackupFilesDir) } // first use, on a Default thread
        OcrService(cacheDir, { ocrLanguages.value }, PageOcrImages(renderer, ::paperCountry), { langs -> TessEngine(dataRoot, langs) }, Dispatchers.Default, { paperSizeForRegion(paperCountry()).name.lowercase() }, threadIdleScheduler())
    }
    val ocr: OcrService by ocrLazy

    /** Frees the layout model and the OCR engine at once when the phone is short of memory or the app is hidden (never while one is running). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        releaseOnTrim(level, { if (layoutLazy.isInitialized()) layoutDetector.releaseIfIdle() }, { if (ocrLazy.isInitialized()) ocr.releaseIfIdle() })
    }

    /**
     * Store changes that must finish even if a screen closes (Pages deletes and moves). One at a time, in the order
     * asked; never cancelled.
     */
    val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Photo import. Its own app-level scope (not [storeScope], which one long import would block), so leaving Home doesn't stop it. */
    val importer: ImportController by lazy { ImportController(CoroutineScope(SupervisorJob() + Dispatchers.IO), contentResolver, pipeline) }


    override fun onCreate() {
        super.onCreate()
        CoroutineScope(Dispatchers.IO).launch { File(cacheDir, "thumbs").deleteRecursively() }  // old thumbnails, replaced by previews/
        CoroutineScope(Dispatchers.IO).launch { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this@PaperleafApp) } // loads PdfBox's font and glyph lists
        CoroutineScope(Dispatchers.IO).launch { exportFiles.cleanOld() }
        migrateManualDefault(
            { settings.getBoolean(MANUAL_DEFAULT_MIGRATED_KEY, false) }, { settings.edit { putBoolean(MANUAL_DEFAULT_MIGRATED_KEY, true) } }, autoCaptureSetting,
        )
        applyNightMode(theme.choice) // no change, so no restart, when it already matches
        settings // starts reading the file in the background, so the first read on the main thread does not wait
    }
}
