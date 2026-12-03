// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

private const val FORMAT_VERSION = 1
private const val MAX_NAME_CODE_POINTS = 120
private const val JSON_NAME = "document.json"
private val UUID_TEXT = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val UUID_REGEX = Regex(UUID_TEXT)
private val PHOTO_REGEX = Regex("page-$UUID_TEXT\\.jpg")
private val DELETING_REGEX = Regex("\\.deleting-$UUID_TEXT")
private const val ORPHAN_MIN_AGE_MS = 10 * 60 * 1000L
private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }

/**
 * Saved scans: `root/documents/<uuid>/document.json` plus `page-<uuid>.jpg` photos. All names on disk are random
 * UUIDs; document names and other user text are never used in a path.
 *
 * A save writes the photo to a temporary file, syncs it, and moves it to its final name; then writes the new JSON to
 * `document.json.tmp`, syncs it and atomically replaces `document.json`. If anything fails, the old `document.json`
 * is untouched. A finished photo that never got into the JSON is left on disk and not listed (a later cleanup step
 * can remove such unlisted `page-*.jpg` files safely).
 *
 * Safe to call from several threads of one store; not designed for several processes.
 *
 * [defaultName] makes the name for an empty one. Its default is English; the app must pass one built on
 * [defaultDocumentName] with the app's chosen language.
 */
class DocumentStore(
    root: File,
    private val clock: () -> Long,
    private val files: FileOps = RealFileOps,
    private val newId: () -> UUID = UUID::randomUUID,
    private val defaultName: (Long) -> String = { defaultDocumentName(it, Locale.ENGLISH, ZoneId.systemDefault()) },
) {
    private val documentsDir = File(root, "documents")
    private val lock = Any()

    /**
     * Valid documents newest first (equal times by id), then damaged folders by name. It also tidies up, and only
     * ever deletes: half-deleted `.deleting-*` folders, and in a valid document any `page-*.jpg` that no page or
     * back side uses and that is more than 10 minutes older than the clock (so a photo still being saved is safe).
     * Damaged documents are never touched. A delete that fails is ignored.
     */
    fun list(): List<DocumentEntry> = synchronized(lock) {
        val children = files.listDirectory(documentsDir)
        children.filter { it.name.matches(DELETING_REGEX) && files.isRealDirectory(it) }.forEach { deleteTreeQuietly(it) }
        val entries = children
            .filter { it.name.matches(UUID_REGEX) && files.isRealDirectory(it) }
            .map { load(it) }
        entries.filterIsInstance<DocumentEntry.Ok>().forEach { removeOrphans(docDir(it.doc.id), it.doc) }
        val ok = entries.filterIsInstance<DocumentEntry.Ok>()
            .sortedWith(compareByDescending<DocumentEntry.Ok> { it.doc.createdAt }.thenBy { it.doc.id })
        val damaged = entries.filterIsInstance<DocumentEntry.Damaged>().sortedBy { it.folder }
        ok + damaged
    }

    /** The saved document [docId]. Throws [StorageException.NotFound] or [StorageException.Damaged]; changes nothing. */
    fun get(docId: String): StoredDocument = synchronized(lock) { open(docId).second }

    private fun removeOrphans(dir: File, doc: StoredDocument) {
        val used = doc.pages.flatMap { listOfNotNull(it.photo, it.back?.photo) }.toSet()
        var now: Long? = null
        for (f in files.listDirectory(dir)) {
            if (!f.name.matches(PHOTO_REGEX) || f.name in used || files.regularFileSize(f) < 0) continue
            val t = now ?: clock().also { now = it }
            if (t - files.lastModified(f) > ORPHAN_MIN_AGE_MS) cleanup(f)
        }
    }

    private fun deleteTreeQuietly(f: File) {
        try { deleteTree(f) } catch (_: IOException) { }
    }

    // Symbolic links are deleted as links, never followed.
    private fun deleteTree(f: File) {
        if (files.isRealDirectory(f)) files.listDirectory(f).forEach { deleteTree(it) }
        files.delete(f)
    }

    fun create(name: String): StoredDocument = synchronized(lock) {
        val now = clock()
        val id = newId().toString()
        val doc = StoredDocument(
            id = id,
            name = cleanName(name).ifEmpty { cleanName(defaultName(now)) },
            createdAt = now,
            pages = emptyList(),
        )
        val dir = docDir(id)
        try {
            files.createDirectory(dir)
            writeJson(dir, doc)
        } catch (e: IOException) {
            // Nothing was committed, so remove the empty folder; list() would otherwise show it as damaged.
            cleanup(File(dir, "$JSON_NAME.tmp")); cleanup(dir)
            throw classify(e)
        }
        doc
    }

    /**
     * Adds one page at the end ([idCard] makes it a card page, written in the same JSON step). [writePhoto] must write the JPEG into the file it is given. [corners] is null or 8
     * relative values from 0 to 1. Throws [StorageException]; on failure the saved document is unchanged.
     */
    fun addPage(docId: String, writePhoto: (File) -> Unit, corners: List<Double>?, idCard: Boolean = false): StoredDocument = synchronized(lock) {
        require(validCorners(corners)) { "corners must be null or 8 finite numbers from 0 to 1" }
        val (dir, doc) = open(docId)
        savePhotoAndJson(dir, writePhoto) { photoName ->
            doc.copy(pages = doc.pages + StoredPage(newId().toString(), photoName, corners, detectedCorners = corners, idCard = idCard))
        }
    }

    /** Renames the document. A name that is empty after trimming throws [IllegalArgumentException]. */
    fun rename(docId: String, name: String): StoredDocument = synchronized(lock) {
        val clean = cleanName(name)
        require(clean.isNotEmpty()) { "name must not be empty" }
        val (dir, doc) = open(docId)
        commit(dir, doc, doc.copy(name = clean))
    }

    /**
     * Deletes the whole document folder. The folder is first renamed to `.deleting-<id>` (one atomic step), so a
     * half-deleted document never shows up; if deleting then fails, [list] finishes it later. Throws
     * [StorageException.NotFound] or [StorageException.WriteFailed]. Works on damaged documents too.
     */
    fun delete(docId: String) = synchronized(lock) {
        if (!docId.matches(UUID_REGEX)) throw StorageException.NotFound(docId)
        val dir = docDir(docId)
        if (!files.isRealDirectory(dir)) throw StorageException.NotFound(docId)
        val doomed = File(documentsDir, ".deleting-$docId")
        try {
            if (files.isRealDirectory(doomed)) deleteTree(doomed) // left by an earlier failed delete
            files.move(dir, doomed)
            files.syncDirectory(documentsDir)
            deleteTree(doomed)
        } catch (e: IOException) {
            throw StorageException.WriteFailed(e)
        }
    }

    /**
     * Changes one page with [change]. The page's [StoredPage.id], photo name and back photo name must stay the same
     * (and a back can't be added or removed here), and the result must still be valid; otherwise
     * [IllegalArgumentException]. If nothing changes, nothing is written.
     */
    fun updatePage(docId: String, pageId: String, change: (StoredPage) -> StoredPage): StoredDocument = synchronized(lock) {
        val (dir, doc) = open(docId)
        if (doc.pages.none { it.id == pageId }) throw StorageException.NotFound(pageId)
        commit(dir, doc, doc.copy(pages = doc.pages.map { if (it.id == pageId) checkedChange(it, change) else it }))
    }

    /**
     * Changes every page with [change] and writes the JSON **once**, so a failure leaves every page as it was. The same
     * checks as [updatePage] apply to each page. If nothing changes, nothing is written.
     */
    fun updatePages(docId: String, change: (StoredPage) -> StoredPage): StoredDocument = synchronized(lock) {
        val (dir, doc) = open(docId)
        commit(dir, doc, doc.copy(pages = doc.pages.map { checkedChange(it, change) }))
    }

    private fun checkedChange(old: StoredPage, change: (StoredPage) -> StoredPage): StoredPage {
        val new = change(old)
        require(new.id == old.id) { "a page id can't change" }
        require(new.photo == old.photo && new.back?.photo == old.back?.photo) { "photo names can't change" }
        require(new.detectedCorners == old.detectedCorners && new.back?.detectedCorners == old.back?.detectedCorners) { "detected corners can't change" }
        require(pageProblem(new) == null) { pageProblem(new)!! }
        new.wordAreas?.let { a -> require(wordAreasProblem(a) == null) { wordAreasProblem(a)!! } }
        return new
    }

    /** Sets the whole set of Word area choices of a page. Invalid areas throw [IllegalArgumentException]. */
    fun setWordAreas(docId: String, pageId: String, areas: StoredWordAreas): StoredDocument =
        updatePage(docId, pageId) { it.copy(wordAreas = areas) }

    /**
     * Sets area [index] to Text or Picture. A table can't be Text ([IllegalArgumentException]). Does nothing if the
     * page has no fresh areas (the page changed since they were found) or the choice is already set.
     */
    fun setAreaChoice(docId: String, pageId: String, index: Int, asText: Boolean): StoredDocument =
        updatePage(docId, pageId) { p ->
            val fresh = p.freshWordAreas()
            if (fresh == null) p else {
                require(index in fresh.areas.indices) { "no such area" }
                p.copy(wordAreas = fresh.copy(areas = fresh.areas.mapIndexed { i, a -> if (i == index) a.copy(asText = asText) else a }))
            }
        }

    /** Moves a page to [toIndex], which is clamped to the valid range. Moving it to where it is writes nothing. */
    fun movePage(docId: String, pageId: String, toIndex: Int): StoredDocument = synchronized(lock) {
        val (dir, doc) = open(docId)
        val page = doc.pages.firstOrNull { it.id == pageId } ?: throw StorageException.NotFound(pageId)
        val rest = doc.pages - page
        commit(dir, doc, doc.copy(pages = rest.toMutableList().apply { add(toIndex.coerceIn(0, rest.size), page) }))
    }

    /**
     * Removes a page. The JSON is replaced first; only then are its photos deleted (a failed delete is left for
     * [list]'s clean-up). The document stays, even with no pages left.
     */
    fun deletePage(docId: String, pageId: String): StoredDocument = synchronized(lock) {
        val (dir, doc) = open(docId)
        val page = doc.pages.firstOrNull { it.id == pageId } ?: throw StorageException.NotFound(pageId)
        val updated = commit(dir, doc, doc.copy(pages = doc.pages - page))
        listOfNotNull(page.photo, page.back?.photo).forEach { cleanup(File(dir, it)) }
        updated
    }

    /**
     * Replaces the photo of one side with a new one, keeping the page's place, id and filter and setting that
     * side's rotation to 0. The old photo is deleted only after the new JSON is saved. A [CardSide.BACK] needs an
     * existing back ([IllegalArgumentException] otherwise). If saving fails, the old photo and JSON are untouched
     * (a finished new photo may stay unlisted until [list]'s clean-up).
     */
    fun replacePhoto(
        docId: String, pageId: String, side: CardSide, writePhoto: (File) -> Unit, corners: List<Double>?,
    ): StoredDocument = synchronized(lock) {
        require(validCorners(corners)) { "corners must be null or 8 finite numbers from 0 to 1" }
        val (dir, doc) = open(docId)
        val page = doc.pages.firstOrNull { it.id == pageId } ?: throw StorageException.NotFound(pageId)
        require(side == CardSide.FRONT || page.back != null) { "this page has no back" }
        val oldPhoto = if (side == CardSide.FRONT) page.photo else page.back!!.photo
        val updated = savePhotoAndJson(dir, writePhoto) { photoName ->
            val new = if (side == CardSide.FRONT) page.copy(photo = photoName, corners = corners, rotation = 0, detectedCorners = corners)
            else page.copy(back = StoredSide(photoName, corners, 0, corners))
            doc.copy(pages = doc.pages.map { if (it.id == pageId) new else it })
        }
        cleanup(File(dir, oldPhoto))
        updated
    }

    /** Adds the back photo of an ID card page. [IllegalArgumentException] if the page isn't `idCard` or has a back. */
    fun addCardBack(docId: String, pageId: String, writePhoto: (File) -> Unit, corners: List<Double>?): StoredDocument =
        synchronized(lock) {
            require(validCorners(corners)) { "corners must be null or 8 finite numbers from 0 to 1" }
            val (dir, doc) = open(docId)
            val page = doc.pages.firstOrNull { it.id == pageId } ?: throw StorageException.NotFound(pageId)
            require(page.idCard && page.back == null) { "page must be an ID card without a back" }
            savePhotoAndJson(dir, writePhoto) { photoName ->
                doc.copy(pages = doc.pages.map { if (it.id == pageId) it.copy(back = StoredSide(photoName, corners, detectedCorners = corners)) else it })
            }
        }

    private fun open(docId: String): Pair<File, StoredDocument> {
        if (!docId.matches(UUID_REGEX)) throw StorageException.NotFound(docId)
        val dir = docDir(docId)
        if (!files.isRealDirectory(dir)) throw StorageException.NotFound(docId)
        return dir to when (val entry = load(dir)) {
            is DocumentEntry.Ok -> entry.doc
            is DocumentEntry.Damaged -> throw StorageException.Damaged(entry.reason)
        }
    }

    /** Writes [updated] as the new JSON unless it equals [old] (then nothing is written). */
    private fun commit(dir: File, old: StoredDocument, updated: StoredDocument): StoredDocument {
        if (updated == old) return old
        try {
            writeJson(dir, updated)
        } catch (e: IOException) {
            cleanup(File(dir, "$JSON_NAME.tmp"))
            throw classify(e)
        }
        return updated
    }

    /** Photo first (temporary file, sync, move), then the JSON built by [build] from the new photo's name. */
    private fun savePhotoAndJson(dir: File, writePhoto: (File) -> Unit, build: (String) -> StoredDocument): StoredDocument {
        val photoName = "page-${newId()}.jpg"
        val photoTmp = File(dir, "$photoName.tmp")
        val updated = build(photoName)
        try {
            files.writePhoto(photoTmp, writePhoto)
            files.sync(photoTmp)
            if (files.regularFileSize(photoTmp) <= 0) throw IOException("The photo file is empty")
            files.move(photoTmp, File(dir, photoName))
            writeJson(dir, updated)
        } catch (e: IOException) {
            cleanup(photoTmp); cleanup(File(dir, "$JSON_NAME.tmp"))
            throw classify(e)
        }
        return updated
    }

    /** The saved photo of a page ([StoredPage.photo]) inside document [docId]. Only reads the path; the file may be missing. */
    fun photoFile(docId: String, photo: String): File {
        require(photo.matches(PHOTO_REGEX)) { "not a page photo name" }
        return File(docDir(docId), photo)
    }

    // Every path comes from a validated UUID, and is checked again to be inside the documents folder.
    private fun docDir(id: String): File {
        require(id.matches(UUID_REGEX))
        val dir = File(documentsDir, id)
        check(dir.toPath().normalize().startsWith(documentsDir.toPath().normalize())) { "path escapes root" }
        return dir
    }

    private fun writeJson(dir: File, doc: StoredDocument) {
        val tmp = File(dir, "$JSON_NAME.tmp")
        files.writeBytes(tmp, json.encodeToString(doc).toByteArray(Charsets.UTF_8))
        files.sync(tmp)
        files.move(tmp, File(dir, JSON_NAME))
        files.syncDirectory(dir) // best effort; the result is not needed because the move already succeeded
    }

    // Only removes our own temporary files and an empty folder just created; failures here must not hide the real error.
    private fun cleanup(file: File) {
        try { files.delete(file) } catch (_: IOException) { }
    }

    private fun load(dir: File): DocumentEntry {
        val folder = dir.name
        fun damaged(reason: String) = DocumentEntry.Damaged(folder, reason)
        val doc = try {
            val bytes = files.readBytes(File(dir, JSON_NAME))
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            val root = json.parseToJsonElement(text).jsonObject
            checkVersion(root)?.let { return damaged(it) }
            json.decodeFromString<StoredDocument>(text)
        } catch (e: IOException) {
            return damaged("document.json can't be read: ${e.message}")
        } catch (e: SerializationException) {
            return damaged("document.json is not valid: ${e.message?.lineSequence()?.first()}")
        } catch (e: IllegalArgumentException) {
            return damaged("document.json is not valid: ${e.message?.lineSequence()?.first()}")
        }
        // Area choices are optional: invalid ones are dropped, the document stays fine.
        val clean = doc.copy(pages = doc.pages.map { p -> if (p.wordAreas?.let { wordAreasProblem(it) } != null) p.copy(wordAreas = null) else p })
        return validate(dir, clean)?.let { damaged(it) } ?: DocumentEntry.Ok(clean)
    }

    private fun checkVersion(root: JsonObject): String? {
        val version = root["formatVersion"]?.jsonPrimitive?.let { runCatching { it.int }.getOrNull() } ?: return null
        return if (version == FORMAT_VERSION) null else "unknown format version $version"
    }

    /** Null if the document is fine, else the reason it is not. */
    private fun validate(dir: File, doc: StoredDocument): String? {
        if (doc.formatVersion != FORMAT_VERSION) return "unknown format version ${doc.formatVersion}"
        if (doc.id != dir.name) return "document id does not match its folder"
        val seenIds = HashSet<String>()
        val seenPhotos = HashSet<String>()
        for (page in doc.pages) {
            if (!page.id.matches(UUID_REGEX) || !seenIds.add(page.id)) return "bad or repeated page id"
            pageProblem(page)?.let { return it }
            for (photo in listOfNotNull(page.photo, page.back?.photo)) {
                if (!seenPhotos.add(photo)) return "photo $photo is used twice"
                if (files.regularFileSize(File(dir, photo)) <= 0) return "photo file $photo is missing or empty"
            }
        }
        return null
    }

    /** What is wrong with the page's own fields (not its files), or null. */
    private fun pageProblem(page: StoredPage): String? {
        sideProblem(page.photo, page.corners, page.rotation, "page")?.let { return it }
        if (!validCorners(page.detectedCorners)) return "page detected corners are not 8 numbers from 0 to 1"
        val back = page.back ?: return null
        if (!validCorners(back.detectedCorners)) return "back detected corners are not 8 numbers from 0 to 1"
        if (!page.idCard) return "a page that is not an ID card has a back side"
        return sideProblem(back.photo, back.corners, back.rotation, "back")
    }

    private fun sideProblem(photo: String, corners: List<Double>?, rotation: Int, what: String): String? = when {
        !photo.matches(PHOTO_REGEX) -> "$what photo name is not a page-<uuid>.jpg file name"
        !validCorners(corners) -> "$what corners are not 8 numbers from 0 to 1"
        rotation !in listOf(0, 90, 180, 270) -> "$what rotation $rotation is not 0, 90, 180 or 270"
        else -> null
    }

    private fun validCorners(c: List<Double>?) = c == null || (c.size == 8 && c.all { it.isFinite() && it in 0.0..1.0 })

    private fun cleanName(name: String): String {
        val t = name.trim()
        return if (t.codePointCount(0, t.length) <= MAX_NAME_CODE_POINTS) t
        else t.substring(0, t.offsetByCodePoints(0, MAX_NAME_CODE_POINTS)).trim()
    }

    private fun classify(e: IOException): StorageException {
        var c: Throwable? = e
        while (c != null) {
            val m = c.message.orEmpty()
            if (m.contains("No space left", ignoreCase = true) || m.contains("ENOSPC")) return StorageException.NoSpace(e)
            c = c.cause
        }
        return StorageException.WriteFailed(e)
    }
}
