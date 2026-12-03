// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.nav

import io.github.kairi99.scanner.storage.CardSide

/** What Export asked for before Check Word file: Create Word file then saves or shares. */
enum class WordAction { SAVE, SHARE }

object Routes {
    const val HOME = "home"
    const val CAMERA = "camera?doc={docId}&mode={mode}&page={pageId}&side={side}"
    const val CORNERS = "corners/{docId}/{pageId}?side={side}"
    const val EDIT = "edit/{docId}?page={pageId}"
    const val PAGES = "pages/{docId}"
    const val DOCUMENT = "document/{docId}"
    const val TEXT = "text/{docId}"
    const val WORD = "word/{docId}?action={action}"
    const val SETTINGS = "settings"
    const val LICENCES = "licences"
    const val SIGN = "sign/{docId}/{pageId}"
    const val SIGNATURES = "signatures"
    const val SIGNATURE_DRAW = "signatures/draw"

    // Navigation names each argument after its {placeholder}, so these must match the patterns above.
    const val ARG_DOC = "docId"
    const val ARG_PAGE = "pageId"
    const val ARG_MODE = "mode"
    const val ARG_SIDE = "side"
    const val ARG_ACTION = "action"

    /** The saved-state key Check Word file sets on the entry below it when Create Word file is tapped (a [WordAction] name). */
    const val RESULT_WORD = "wordChecked"

    /** The argument names each route pattern declares (checked against its placeholders by a test). */
    val ARGS: Map<String, List<String>> = mapOf(
        HOME to emptyList(),
        CAMERA to listOf(ARG_DOC, ARG_MODE, ARG_PAGE, ARG_SIDE),
        CORNERS to listOf(ARG_DOC, ARG_PAGE, ARG_SIDE),
        EDIT to listOf(ARG_DOC, ARG_PAGE),
        PAGES to listOf(ARG_DOC),
        DOCUMENT to listOf(ARG_DOC),
        TEXT to listOf(ARG_DOC),
        WORD to listOf(ARG_DOC, ARG_ACTION),
        SETTINGS to emptyList(),
        LICENCES to emptyList(),
        SIGN to listOf(ARG_DOC, ARG_PAGE),
        SIGNATURES to emptyList(),
        SIGNATURE_DRAW to emptyList(),
    )

    private val PLAIN_ID = Regex("[A-Za-z0-9-]{1,64}")
    private fun plain(id: String) = id.also { require(PLAIN_ID.matches(it)) { "not a plain id" } }

    /** Edit for [docId], opened on [pageId] (the first page when null). */
    fun edit(docId: String, pageId: String?) = "edit/${plain(docId)}" + (pageId?.let { "?page=${plain(it)}" } ?: "")

    /** Pages (reorder, add, delete) for [docId]. */
    fun pages(docId: String) = "pages/${plain(docId)}"

    /** Place signature on one page. */
    fun sign(docId: String, pageId: String) = "sign/${plain(docId)}/${plain(pageId)}"

    /** Adjust corners for one side of a page. */
    fun corners(docId: String, pageId: String, side: CardSide) = "corners/${plain(docId)}/${plain(pageId)}?side=${side.name.lowercase()}"

    /** The camera for a new scan (from Home). */
    fun cameraNew() = "camera?mode=new"

    /** The camera adding pages to [docId]. */
    fun cameraAdd(docId: String) = "camera?doc=${plain(docId)}&mode=add"

    /** The camera taking one new photo for [side] of [pageId]. */
    fun cameraRetake(docId: String, pageId: String, side: CardSide) =
        "camera?doc=${plain(docId)}&mode=retake&page=${plain(pageId)}&side=${side.name.lowercase()}"

    /** Where camera Done goes: Edit on the page saved last. */
    fun cameraDone(docId: String, latestPageId: String) = edit(docId, latestPageId)

    /** Copy text for [docId]. */
    fun text(docId: String) = "text/${plain(docId)}"

    /** Check Word file for [docId]; [action] is what Create Word file finishes. */
    fun word(docId: String, action: WordAction) = "word/${plain(docId)}?action=${action.name.lowercase()}"

    /** Where a Home row goes. */
    fun document(docId: String) = "document/${plain(docId)}"
}

/** Where the camera's latest-page thumbnail goes: Edit on top of the camera, or null while saving, in Retake mode, or before a page is saved. */
fun thumbnailEditRoute(latest: Pair<String, String>?, capturing: Boolean, retake: Boolean): String? =
    if (capturing || retake) null else latest?.let { (doc, page) -> Routes.edit(doc, page) }

/** Done and Close only leave while the camera is the shown screen, so a second tap can't pop Home too. */
fun shouldLeaveCamera(currentRoute: String?) = currentRoute == Routes.CAMERA

/** Back and Done on Edit leave only while Edit is shown, for the same reason. */
fun shouldLeaveEdit(currentRoute: String?) = currentRoute == Routes.EDIT

/** Back, Apply and Cancel on Adjust corners leave only while it is shown. */
fun shouldLeaveCorners(currentRoute: String?) = currentRoute == Routes.CORNERS

/** Back, Done and the end of a deleted scan leave Pages only while it is shown. */
fun shouldLeavePages(currentRoute: String?) = currentRoute == Routes.PAGES

/** Back, Done and the end of a deleted scan leave the Document page only while it is shown. */
fun shouldLeaveDocument(currentRoute: String?) = currentRoute == Routes.DOCUMENT

/** Back leaves Settings only while it is shown. */
fun shouldLeaveSettings(currentRoute: String?) = currentRoute == Routes.SETTINGS

/** Back leaves Licences only while it is shown. */
fun shouldLeaveLicences(currentRoute: String?) = currentRoute == Routes.LICENCES

/** Back leaves Copy text only while it is shown. */
fun shouldLeaveText(currentRoute: String?) = currentRoute == Routes.TEXT

/** Back leaves Check Word file only while it is shown. */
fun shouldLeaveWord(currentRoute: String?) = currentRoute == Routes.WORD

/** Back leaves Signatures only while it is shown. */
fun shouldLeaveSignatures(currentRoute: String?) = currentRoute == Routes.SIGNATURES

/** Back, Cancel and Save leave Draw signature only while it is shown. */
fun shouldLeaveSignatureDraw(currentRoute: String?) = currentRoute == Routes.SIGNATURE_DRAW

/** Back, Done and Delete on Place signature leave only while it is shown. */
fun shouldLeaveSign(currentRoute: String?) = currentRoute == Routes.SIGN
