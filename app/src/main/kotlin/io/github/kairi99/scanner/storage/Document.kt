// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.word.AreaFlag
import io.github.kairi99.scanner.word.AreaKind
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * One saved page. [photo] is only a file name (`page-<uuid>.jpg`) inside the document's folder, never a path.
 * [corners] are 8 relative values (0 to 1): top-left, top-right, bottom-right, bottom-left, in the photo as saved
 * (after its EXIF rotation), or null for the full image. [rotation] is 0, 90, 180 or 270.
 */
@Serializable
data class StoredPage(
    val id: String,
    val photo: String,
    val corners: List<Double>?,
    val rotation: Int = 0,
    val filter: PageFilter = PageFilter.ENHANCE,
    val idCard: Boolean = false,
    val back: StoredSide? = null,
    /** The corners found when this photo was first saved (what Reset goes back to). Null for older pages. Never edited. */
    val detectedCorners: List<Double>? = null,
    /** The Word export's area choices for this page. Only used while fresh, see [freshWordAreas]. */
    val wordAreas: StoredWordAreas? = null,
    /** Signatures placed on this page. Drawn after the filter by PageRenderer; boxes are 0 to 1 of the rendered page. */
    val signatures: List<PlacedSignature> = emptyList(),
)

/** A saved signature ([sigId]) placed on a page. [box] is x0, y0, x1, y1 (0 to 1 of the rendered page). */
@Serializable
data class PlacedSignature(val sigId: String, val box: List<Double>)

/** Area choices for the Word export. Words are not stored (they come from the OCR cache). Kinds and flags are names. */
@Serializable
data class StoredWordAreas(val geometryKey: String, val areas: List<StoredArea>, val flags: Set<String> = emptySet()) {
    /** Flags this version knows; unknown names are ignored. */
    fun areaFlags(): Set<AreaFlag> = flags.mapNotNull { n -> AreaFlag.entries.firstOrNull { it.name == n } }.toSet()
}

/** [box] is x0, y0, x1, y1 (0 to 1). */
@Serializable
data class StoredArea(val box: List<Double>, val kind: String, val asText: Boolean) {
    /** An unknown name is OTHER. */
    fun areaKind(): AreaKind = AreaKind.entries.firstOrNull { it.name == kind } ?: AreaKind.OTHER
}

/** The stored areas only while they still fit the page's geometry (corners, rotation, photos); a filter change keeps them. */
fun StoredPage.freshWordAreas(): StoredWordAreas? = wordAreas?.takeIf { it.geometryKey == editKey(this) }

/** What is wrong with [a], or null. */
internal fun wordAreasProblem(a: StoredWordAreas): String? = a.areas.firstNotNullOfOrNull { x ->
    when {
        x.box.size != 4 || x.box.any { !it.isFinite() || it !in 0.0..1.0 } || x.box[0] >= x.box[2] || x.box[1] >= x.box[3] -> "a Word area box is not valid"
        x.kind == AreaKind.TABLE.name && x.asText -> "a table can't be Text"
        else -> null
    }
}

/** The back of an ID card page: same meaning as the front fields of [StoredPage]. */
@Serializable
data class StoredSide(val photo: String, val corners: List<Double>?, val rotation: Int = 0, val detectedCorners: List<Double>? = null)

enum class CardSide { FRONT, BACK }

@Serializable
data class StoredDocument(
    val formatVersion: Int = 1,
    val id: String,
    val name: String,
    val createdAt: Long,
    val pages: List<StoredPage>,
)

sealed interface DocumentEntry {
    data class Ok(val doc: StoredDocument) : DocumentEntry

    /** A document folder that can't be read. It is shown, never deleted or changed. */
    data class Damaged(val folder: String, val reason: String) : DocumentEntry
}

/** Why a storage call failed. Existing pages are never touched when one of these is thrown. */
sealed class StorageException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotFound(docId: String) : StorageException("No saved document with id '$docId'")
    class Damaged(reason: String) : StorageException("Document is damaged: $reason")
    class NoSpace(cause: Throwable) : StorageException("The phone's storage is full", cause)
    class WriteFailed(cause: Throwable) : StorageException("Could not save: ${cause.message}", cause)
}

// Fixed in code so the PC and every Android version give the same text (no full stop, no locale data).
private val MONTHS_EN = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val MONTHS_ES = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

/** The fixed short month name (1 to 12) used in default names and in dates on Home. Any `es` locale gives Spanish. */
fun shortMonthName(month: Int, locale: Locale): String =
    (if (locale.language.equals("es", ignoreCase = true)) MONTHS_ES else MONTHS_EN)[month - 1]

/**
 * "Scan 1 Dec 2026" (English) or "Escaneo 1 dic 2026" (Spanish). Any `es` locale gives Spanish and everything else
 * English, because the app only supports en and es. The date is worked out in [zone].
 *
 * The caller must pass the **app's chosen language** (from the activity's language-wrapped context, see
 * `withAppLanguage`), not `Locale.getDefault()`, which may be a language the app doesn't show.
 */
fun defaultDocumentName(epochMillis: Long, locale: Locale, zone: ZoneId): String {
    val date = Instant.ofEpochMilli(epochMillis).atZone(zone)
    val spanish = locale.language.equals("es", ignoreCase = true)
    return "${if (spanish) "Escaneo" else "Scan"} ${date.dayOfMonth} ${shortMonthName(date.monthValue, locale)} ${date.year}"
}
