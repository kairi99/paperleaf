// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.storage.StoredPage
import io.github.kairi99.scanner.word.DocxPage
import io.github.kairi99.scanner.word.DocxWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** What the export reads from the saved scan. Pages are only read, never changed. */
interface ExportSource {
    /** One page as a full-resolution JPEG (quality 92, long side at most 4000) for an image export. */
    suspend fun image(page: StoredPage, watermark: WatermarkSpec?): PdfJpeg
    /** One page as PDF input (rendered and read when its turn comes). */
    fun pdfPage(page: StoredPage, watermark: WatermarkSpec?): PdfPageInput
    /** One page of a Word file: text from its areas, pictures cropped from the unfiltered page. At most one page image is alive. */
    suspend fun wordPage(page: StoredPage): DocxPage
    /** The watermark as a PNG with a transparent background, for the Word file's header. */
    fun watermarkPng(spec: WatermarkSpec): ByteArray
}

/** The Android document layer (ContentResolver and DocumentsContract), behind an interface so the logic runs on the PC. Uris are strings. */
interface Documents {
    /** A stream that replaces the file at [uri]. Closing it must report errors. */
    fun open(uri: String): OutputStream
    /** Tries to delete the file; false when it could not. Never throws. */
    fun delete(uri: String): Boolean
    /** The file names already in the picked folder. */
    fun listNames(tree: String): Set<String>
    /** Creates an empty file in the picked folder and returns its uri. Throws when it can't. */
    fun create(tree: String, name: String, mime: String): String
}

class ExportedFile(val name: String, val file: File, val mime: String)

/** The files of one export (PDF, Word, Image in that order), in the session folder under cacheDir/exports/. */
class ExportSession(val dir: File, val files: List<ExportedFile>)

enum class Phase { EXPORTING, RECOGNISING, WORD }

sealed interface BuildResult {
    class Built(val session: ExportSession) : BuildResult
    /** OCR failed on [count] pages; nothing was written. */
    class OcrMissing(val count: Int) : BuildResult
}

sealed interface SaveResult {
    /** [names] are the names actually saved, in the order of the session's files. */
    class Saved(val names: List<String>) : SaveResult
    /** Nothing was saved. [cleanupFailed]: an unfinished file could not be removed. */
    class Failed(val cleanupFailed: Boolean) : SaveResult
}

/**
 * Builds the files in a temporary session folder, one page at a time (render, write, release), then copies them to the phone.
 * Cancelling stops between pages and deletes the session. A shared session is never deleted here: ExportFiles.cleanOld does it later.
 */
class ExportRunner(
    private val source: ExportSource,
    private val newSession: () -> File,
    private val newSink: (File) -> PdfSink,
    private val docs: Documents,
    private val io: CoroutineDispatcher,
) {
    suspend fun build(
        req: ExportRequest, pages: List<StoredPage>, fallbackName: String, allowMissingText: Boolean, onProgress: (ExportProgress) -> Unit,
    ): BuildResult = withContext(io) {
        val dir = newSession()
        var ok = false
        try {
            val n = pages.size
            val base = baseName(req.name, fallbackName)
            val files = mutableListOf<ExportedFile>()
            val formats = req.formats.sorted() // PDF, Word, Image
            for ((fi, format) in formats.withIndex()) {
                ensureActive()
                val progress = { phase: Phase, i: Int -> onProgress(ExportProgress(phase, i, n, fi + 1, formats.size)) }
                if (format == ExportFormat.PDF) {
                    val file = File(dir, "$base.pdf")
                    val inputs = pages.mapIndexed { i, p ->
                        val input = source.pdfPage(p, req.watermark)
                        PdfPageInput(
                            input.paperHint,
                            { progress(Phase.EXPORTING, i + 1); input.jpeg() },
                            { progress(Phase.RECOGNISING, i + 1); input.text() },
                        )
                    }
                    val result = file.outputStream().buffered().use { PdfWriter(req.searchable) { newSink(dir) }.write(inputs, it, {}, allowMissingText, req.password) }
                    if (result is PdfResult.OcrMissing) return@withContext BuildResult.OcrMissing(result.pageNumbers.size)
                    files += ExportedFile(file.name, file, format.mime)
                } else if (format == ExportFormat.WORD) {
                    val file = File(dir, "$base.docx")
                    // One page at a time; the pictures' JPEG bytes of all pages wait here until the writer finishes.
                    val docxPages = pages.mapIndexed { i, p ->
                        ensureActive()
                        progress(Phase.WORD, i + 1)
                        source.wordPage(p)
                    }
                    ensureActive()
                    val png = req.watermark?.let { source.watermarkPng(it) }
                    file.outputStream().buffered().use { DocxWriter().write(it, docxPages, png) }
                    files += ExportedFile(file.name, file, format.mime)
                } else {
                    val names = numberedImageNames(base, n) { false }
                    names.forEachIndexed { i, name ->
                        ensureActive()
                        progress(Phase.EXPORTING, i + 1)
                        val file = File(dir, name)
                        file.writeBytes(source.image(pages[i], req.watermark).bytes) // written before the next page is rendered
                        files += ExportedFile(name, file, format.mime)
                    }
                }
            }
            ensureActive()
            ok = true
            BuildResult.Built(ExportSession(dir, files))
        } finally {
            if (!ok) dir.deleteRecursively()
        }
    }

    /** One file at the uri the system picker created (a PDF or a single image). */
    suspend fun saveToFile(session: ExportSession, uri: String): SaveResult = save(session) { created ->
        created += uri
        copy(session.files.single().file, uri)
        listOf(session.files.single().name)
    }

    /** Several files into a picked folder, each with its own type, never over an existing name. */
    suspend fun saveToTree(session: ExportSession, tree: String): SaveResult = save(session) { created ->
        val existing = docs.listNames(tree)
        val names = freeNames(session.files.map { it.name }) { it in existing }
        session.files.forEachIndexed { i, f ->
            currentCoroutineContext().ensureActive()
            val uri = docs.create(tree, names[i], f.mime)
            created += uri
            copy(f.file, uri)
        }
        names
    }

    // Success only when every stream was closed without error. Any failure or cancel tries to delete everything this export created.
    private suspend fun save(session: ExportSession, body: suspend (MutableList<String>) -> List<String>): SaveResult {
        val created = mutableListOf<String>()
        try {
            return SaveResult.Saved(withContext(io) { body(created) })
        } catch (e: Throwable) {
            val cleanupFailed = withContext(NonCancellable + io) {
                session.dir.deleteRecursively()
                created.map { docs.delete(it) }.any { !it }
            }
            if (e is CancellationException) { cleanupFailedOnCancel = cleanupFailed; throw e }
            if (e is Error && e !is OutOfMemoryError) throw e
            return SaveResult.Failed(cleanupFailed)
        }
    }

    @Volatile private var cleanupFailedOnCancel = false

    /** True once if the last cancelled save could not remove an unfinished file. */
    fun takeCleanupFailed(): Boolean = cleanupFailedOnCancel.also { cleanupFailedOnCancel = false }

    /** Deletes a file the system picker created before the build ran (a cancelled or failed build leaves it empty). False when it can't. */
    suspend fun discard(uri: String): Boolean = withContext(NonCancellable + io) { docs.delete(uri) }

    private fun copy(from: File, uri: String) {
        from.inputStream().use { input -> docs.open(uri).use { out -> input.copyTo(out) } } // close() errors propagate
    }
}
