// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.nav

import io.github.kairi99.scanner.storage.CardSide
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test

class RoutesTest {
    @Test fun cameraDoneRouteOpensLatestPage() {
        assertThat(Routes.cameraDone("doc-1", "page-9")).isEqualTo("edit/doc-1?page=page-9")
        assertThat(Routes.EDIT).isEqualTo("edit/{docId}?page={pageId}")
    }

    @Test fun homeRowOpensDocument() {
        assertThat(Routes.document("doc-1")).isEqualTo("document/doc-1")
    }

    @Test fun idsThatAreNotPlainAreRejected() {
        assertThatThrownBy { Routes.edit("a/b", null) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(Routes.edit("doc-1", null)).isEqualTo("edit/doc-1")
    }

    @Test fun editIsLeftOnlyWhileShown() {
        assertThat(shouldLeaveEdit(Routes.EDIT)).isTrue()
        assertThat(shouldLeaveEdit(Routes.HOME)).isFalse()
    }

    @Test fun cornersRouteCarriesPageAndSide() {
        assertThat(Routes.corners("doc-1", "page-2", CardSide.FRONT)).isEqualTo("corners/doc-1/page-2?side=front")
        assertThat(Routes.corners("doc-1", "page-2", CardSide.BACK)).isEqualTo("corners/doc-1/page-2?side=back")
        assertThat(Routes.CORNERS).isEqualTo("corners/{docId}/{pageId}?side={side}")
        assertThatThrownBy { Routes.corners("doc-1", "a/b", CardSide.FRONT) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(shouldLeaveCorners(Routes.CORNERS)).isTrue()
        assertThat(shouldLeaveCorners(Routes.EDIT)).isFalse()
    }

    @Test fun cameraRoutesCarryModeDocPageAndSide() {
        assertThat(Routes.CAMERA).isEqualTo("camera?doc={docId}&mode={mode}&page={pageId}&side={side}")
        assertThat(Routes.cameraNew()).isEqualTo("camera?mode=new")
        assertThat(Routes.cameraAdd("doc-1")).isEqualTo("camera?doc=doc-1&mode=add")
        assertThat(Routes.cameraRetake("doc-1", "page-2", CardSide.BACK)).isEqualTo("camera?doc=doc-1&mode=retake&page=page-2&side=back")
        assertThatThrownBy { Routes.cameraAdd("a&b") }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { Routes.cameraRetake("doc-1", "a/b", CardSide.FRONT) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(shouldLeaveCamera(Routes.CAMERA)).isTrue()
    }

    @Test fun pagesRouteCarriesDocument() {
        assertThat(Routes.pages("doc-1")).isEqualTo("pages/doc-1")
        assertThat(Routes.PAGES).isEqualTo("pages/{docId}")
        assertThat(shouldLeavePages(Routes.PAGES)).isTrue()
        assertThat(shouldLeavePages(Routes.HOME)).isFalse()
    }

    @Test fun textRouteCarriesDocument() {
        assertThat(Routes.text("doc-1")).isEqualTo("text/doc-1")
        assertThat(Routes.TEXT).isEqualTo("text/{docId}")
        assertThat(shouldLeaveText(Routes.TEXT)).isTrue()
        assertThat(shouldLeaveText(Routes.HOME)).isFalse()
    }

    @Test fun everyRoutePlaceholderHasMatchingArgument() {
        val routes = listOf(Routes.HOME, Routes.CAMERA, Routes.CORNERS, Routes.EDIT, Routes.PAGES, Routes.DOCUMENT, Routes.TEXT, Routes.WORD, Routes.SETTINGS, Routes.LICENCES, Routes.SIGN, Routes.SIGNATURES, Routes.SIGNATURE_DRAW)
        for (route in routes) {
            val placeholders = Regex("\\{(\\w+)\\}").findAll(route).map { it.groupValues[1] }.toSet()
            assertThat(Routes.ARGS[route]).describedAs(route).isNotNull()
            assertThat(Routes.ARGS.getValue(route).toSet()).describedAs(route).isEqualTo(placeholders)
        }
        assertThat(Routes.ARGS.keys).containsExactlyInAnyOrderElementsOf(routes)
    }

    @Test fun thumbnailOpensEditOverCamera() {
        // The route is plain Edit on the latest page; it is navigated to without popping the camera.
        assertThat(thumbnailEditRoute("doc-1" to "page-9", capturing = false, retake = false)).isEqualTo("edit/doc-1?page=page-9")
        assertThat(thumbnailEditRoute(null, capturing = false, retake = false)).isNull() // nothing saved yet
        assertThat(thumbnailEditRoute("doc-1" to "page-9", capturing = true, retake = false)).isNull() // saving
        assertThat(thumbnailEditRoute("doc-1" to "page-9", capturing = false, retake = true)).isNull() // retake mode
    }

    @Test fun wordRouteCarriesDocumentAndAction() {
        assertThat(Routes.WORD).isEqualTo("word/{docId}?action={action}")
        assertThat(Routes.word("doc-1", WordAction.SAVE)).isEqualTo("word/doc-1?action=save")
        assertThat(Routes.word("doc-1", WordAction.SHARE)).isEqualTo("word/doc-1?action=share")
        assertThatThrownBy { Routes.word("a/b", WordAction.SAVE) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(shouldLeaveWord(Routes.WORD)).isTrue()
        assertThat(shouldLeaveWord(Routes.EDIT)).isFalse()
    }
}
