// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import io.github.kairi99.scanner.storage.DocumentEntry
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.FileOps
import io.github.kairi99.scanner.storage.RealFileOps
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

const val MAX_SIGNATURES = 3

/** Shortest stroke that counts as a signature, as a fraction of the pad width (see [strokeLength]). */
const val MIN_STROKE_LENGTH = 0.02

enum class Ink { BLACK, BLUE }

/** One pen-down to pen-up line. [points] is x0, y0, x1, y1, ... each 0 to 1 of the pad box. */
@Serializable
data class SignatureStroke(val points: List<Double>)

/** [aspect] is the pad width / height when it was drawn: points are 0 to 1 of each side separately, so this keeps the shape. */
@Serializable
data class StoredSignature(val id: String, val createdAt: Long, val ink: Ink, val aspect: Double, val strokes: List<SignatureStroke>)

/** Never log or print strokes: they are the person's handwriting. */
/** Length in pad-width units: y is scaled by 1 / [aspect] (pad width / height) because points are 0 to 1 of each side. */
fun strokeLength(s: SignatureStroke, aspect: Double): Double =
    (2 until s.points.size step 2).sumOf { kotlin.math.hypot(s.points[it] - s.points[it - 2], (s.points[it + 1] - s.points[it - 1]) / aspect) }

/** Save needs at least one stroke longer than [MIN_STROKE_LENGTH]. */
fun canSaveSignature(strokes: List<SignatureStroke>, aspect: Double) = strokes.any { strokeLength(it, aspect) > MIN_STROKE_LENGTH }

class TooManySignatures : Exception("At most $MAX_SIGNATURES signatures")

private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** Signatures as `dir/<uuid>.json`, written with a temporary file, sync and atomic rename. Only the app's private storage. */
class SignatureStore(
    private val dir: File, private val clock: () -> Long = System::currentTimeMillis,
    private val files: FileOps = RealFileOps, private val newId: () -> UUID = UUID::randomUUID,
) {
    private val lock = Any()

    /** Saved signatures, oldest first. A file that can't be read or isn't valid is skipped, never deleted. */
    fun list(): List<StoredSignature> = synchronized(lock) {
        files.listDirectory(dir).filter { it.name.endsWith(".json") }.mapNotNull { f ->
            try {
                val s = json.decodeFromString<StoredSignature>(String(files.readBytes(f), Charsets.UTF_8))
                s.takeIf { it.id + ".json" == f.name && ID.matches(it.id) && valid(it) }
            } catch (_: Exception) { null }
        }.sortedWith(compareBy({ it.createdAt }, { it.id }))
    }

    private fun valid(s: StoredSignature) = s.aspect.isFinite() && s.aspect > 0 && s.strokes.all { st -> st.points.size % 2 == 0 && st.points.all { it.isFinite() && it in 0.0..1.0 } }

    /** Saves a new signature. Throws [TooManySignatures] at 3, [IllegalArgumentException] for an empty or invalid drawing, [IOException] if writing fails. */
    fun save(ink: Ink, aspect: Double, strokes: List<SignatureStroke>): StoredSignature = synchronized(lock) {
        if (list().size >= MAX_SIGNATURES) throw TooManySignatures()
        val s = StoredSignature(newId().toString(), clock(), ink, aspect, strokes)
        require(aspect.isFinite() && aspect > 0 && canSaveSignature(strokes, aspect) && valid(s)) { "not a valid signature" }
        files.createDirectory(dir)
        val tmp = File(dir, "${s.id}.json.tmp")
        try {
            files.writeBytes(tmp, json.encodeToString(s).toByteArray(Charsets.UTF_8))
            files.sync(tmp)
            files.move(tmp, File(dir, "${s.id}.json"))
        } catch (e: IOException) {
            try { files.delete(tmp) } catch (_: IOException) { }
            throw e
        }
        files.syncDirectory(dir)
        s
    }

    fun delete(id: String) = synchronized(lock) {
        require(ID.matches(id)) { "not a signature id" }
        files.delete(File(dir, "$id.json"))
    }
}

/** Pages across all documents that use signature [sigId]. A damaged document is skipped. */
fun pagesUsingSignature(docs: DocumentStore, sigId: String): Int =
    docs.list().filterIsInstance<DocumentEntry.Ok>().sumOf { e -> e.doc.pages.count { p -> p.signatures.any { it.sigId == sigId } } }

/** Removes [sigId] from every page that uses it (one JSON write per document), then deletes the signature itself. */
fun deleteSignature(sigs: SignatureStore, docs: DocumentStore, sigId: String) {
    docs.list().filterIsInstance<DocumentEntry.Ok>().filter { e -> e.doc.pages.any { p -> p.signatures.any { it.sigId == sigId } } }.forEach { e ->
        docs.updatePages(e.doc.id) { p -> if (p.signatures.any { it.sigId == sigId }) p.copy(signatures = p.signatures.filter { it.sigId != sigId }) else p }
    }
    sigs.delete(sigId)
}
