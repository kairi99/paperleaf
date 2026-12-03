// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.signature

import io.github.kairi99.scanner.edit.EditActions
import io.github.kairi99.scanner.imaging.filters.PageFilter
import io.github.kairi99.scanner.render.editKey
import io.github.kairi99.scanner.render.previewKey
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.storage.DocumentStore
import io.github.kairi99.scanner.storage.PlacedSignature
import io.github.kairi99.scanner.storage.StoredPage
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.BasicStroke
import java.awt.Color
import java.awt.image.BufferedImage
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class SignaturePlacementTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ids = AtomicLong()
    private val store by lazy { DocumentStore(tmp.root, { 1_000L }, newId = { UUID(0, ids.incrementAndGet()) }) }
    private val sig = StoredSignature("s1", 1, Ink.BLUE, 2.0, listOf(SignatureStroke(listOf(0.0, 0.5, 1.0, 0.5))))
    private val page = StoredPage("p", "page-00000000-0000-0000-0000-000000000001.jpg", null, signatures = listOf(PlacedSignature("s1", listOf(0.6, 0.8, 0.9, 0.9))))
    private val pageAspect = 0.707

    private fun docWith(box: List<Double>): Pair<String, String> {
        val d = store.create("T")
        val p = store.addPage(d.id, { it.writeText("jpeg") }, null).pages.single()
        store.updatePage(d.id, p.id) { it.copy(signatures = listOf(PlacedSignature("s1", box))) }
        return d.id to p.id
    }

    @Test fun signatureFollowsRotation() {
        val (d, p) = docWith(listOf(0.6, 0.8, 0.9, 0.9))
        val a = EditActions(store, d)
        val once = a.rotate(p, CardSide.FRONT).pages.single().signatures.single().box
        // lower right becomes lower left: (x, y) -> (1 - y, x)
        assertThat(once).usingElementComparator { x, y -> if (Math.abs(x - y) < 1e-9) 0 else 1 }.containsExactly(0.1, 0.6, 0.2, 0.9)
        repeat(3) { a.rotate(p, CardSide.FRONT) }
        assertThat(store.get(d).pages.single().signatures.single().box).usingElementComparator { x, y -> if (Math.abs(x - y) < 1e-9) 0 else 1 }.containsExactly(0.6, 0.8, 0.9, 0.9)
    }

    @Test fun signatureKeptAfterCrop() {
        val (d, p) = docWith(listOf(0.6, 0.8, 0.9, 0.9))
        val corners = listOf(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
        val after = store.updatePage(d, p) { it.copy(corners = corners) }.pages.single() // what Adjust corners saves
        assertThat(after.signatures.single().box).containsExactly(0.6, 0.8, 0.9, 0.9)
        // a different page shape keeps the relative position, and is only made right-shaped and inside the page
        val fit = fittedBox(listOf(0.6, 0.8, 0.9, 0.9), 2.0, 1.0)
        assertThat(fit[0] + (fit[2] - fit[0]) / 2).isEqualTo(0.75, org.assertj.core.data.Offset.offset(1e-9))
        assertThat(fit.all { it in 0.0..1.0 }).isTrue()
    }

    @Test fun signatureDrawnAfterFilter() {
        // a "filter" that turns a white page grey, then the signature: the ink must be the pen colour, not filtered
        val img = BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(120, 120, 120); g.fillRect(0, 0, 200, 100) // filtered page
        val geo = signatureGeometry(listOf(0.1, 0.1, 0.9, 0.9), sig, 200, 100)
        g.color = Color(geo.argb); g.stroke = BasicStroke(geo.widthPx)
        geo.strokes.forEach { s -> g.drawLine(s.points[0].toInt(), s.points[1].toInt(), s.points[2].toInt(), s.points[3].toInt()) }
        g.dispose()
        assertThat(img.getRGB(100, 50) and 0xFFFFFF).isEqualTo(0x1B55C9)
        assertThat(img.getRGB(2, 2) and 0xFFFFFF).isEqualTo(0x787878)
        // fitted into the box with the pad's 2:1 shape: the box is 160 x 80 px, so the line spans 160 px wide
        assertThat(geo.strokes.single().points.toList()).containsExactly(20f, 50f, 180f, 50f)
    }

    @Test fun previewKeyChangesWithSignature() {
        val bare = page.copy(signatures = emptyList())
        assertThat(previewKey(bare)).isEqualTo(editKey(bare))
        assertThat(previewKey(page)).isNotEqualTo(previewKey(bare))
        assertThat(previewKey(page.copy(signatures = listOf(PlacedSignature("s1", listOf(0.5, 0.8, 0.8, 0.9)))))).isNotEqualTo(previewKey(page))
        assertThat(previewKey(page)).isEqualTo(previewKey(page.copy())).hasSize(12)
    }

    @Test fun previewKeyChangesWithSignatureDrawingVersion() {
        val sigs = page.signatures.joinToString(";") { s -> s.sigId + ":" + s.box.joinToString(",") { String.format(java.util.Locale.ROOT, "%.6f", it) } }
        val old = java.security.MessageDigest.getInstance("SHA-256").digest("${editKey(page)}|$sigs".toByteArray()).joinToString("") { "%02x".format(it) }.take(12)
        assertThat(page.signatures).isNotEmpty()
        assertThat(previewKey(page)).isNotEqualTo(old)
        assertThat(previewKey(page.copy(signatures = emptyList()))).isEqualTo(editKey(page))
    }

    @Test fun editKeyIgnoresSignature() {
        assertThat(editKey(page)).isEqualTo(editKey(page.copy(signatures = emptyList())))
        assertThat(editKey(page.copy(filter = PageFilter.BW))).isEqualTo(editKey(page))
    }

    @Test fun placementStaysInsidePage() {
        fun inside(b: List<Double>) = b.all { it in -1e-9..1 + 1e-9 } && b[0] < b[2] && b[1] < b[3]
        for (pa in listOf(0.5, 0.707, 1.0, 1.5)) for (sa in listOf(0.4, 2.0, 5.0)) {
            val d = defaultBox(sa, pa)
            assertThat(inside(d)).isTrue()
            assertThat(d[2] - d[0]).isLessThanOrEqualTo(0.30 + 1e-9)
            assertThat(d[0]).isGreaterThan(0.3) // near the lower right
            var b = d
            repeat(80) { b = movedBox(b, 0.05, 0.05); assertThat(inside(b)).isTrue() }
            repeat(80) { b = movedBox(b, -0.05, -0.05); assertThat(inside(b)).isTrue() }
            repeat(40) { b = sizedBox(b, 1 + SIZE_STEP, sa, pa); assertThat(inside(b)).isTrue() }
            repeat(80) { b = sizedBox(b, 1 - SIZE_STEP, sa, pa); assertThat(inside(b)).isTrue() }
            for (c in BoxCorner.entries) for (pt in listOf(-3.0 to -3.0, 0.5 to 0.5, 4.0 to 4.0)) {
                val r = cornerDraggedBox(d, c, pt.first, pt.second, sa, pa)
                assertThat(inside(r)).isTrue()
                assertThat((r[2] - r[0]) * pa / (r[3] - r[1])).isEqualTo(sa, org.assertj.core.data.Offset.offset(1e-6)) // shape kept
            }
        }
        assertThat(fittedBox(listOf(Double.NaN, 0.0, 1.0, 1.0), 2.0, pageAspect)).isEqualTo(defaultBox(2.0, pageAspect))
    }

    @Test fun nudgeAndResizeWithoutDrag() {
        val b = defaultBox(2.0, pageAspect)
        val right = movedBox(b, NUDGE_STEP, 0.0)
        assertThat(right[0]).isEqualTo(b[0] + 0.02, org.assertj.core.data.Offset.offset(1e-9)).isEqualTo(Math.min(b[0] + 0.02, 1 - (b[2] - b[0])), org.assertj.core.data.Offset.offset(1e-9))
        val left = movedBox(b, -NUDGE_STEP, 0.0)
        assertThat(left[0]).isEqualTo(b[0] - 0.02, org.assertj.core.data.Offset.offset(1e-9))
        val bigger = sizedBox(left, 1 + SIZE_STEP, 2.0, pageAspect)
        assertThat(bigger[2] - bigger[0]).isEqualTo((left[2] - left[0]) * 1.1, org.assertj.core.data.Offset.offset(1e-9))
        val smaller = sizedBox(left, 1 - SIZE_STEP, 2.0, pageAspect)
        assertThat(smaller[2] - smaller[0]).isEqualTo((left[2] - left[0]) * 0.9, org.assertj.core.data.Offset.offset(1e-9))
    }

    @Test fun missingOrInvalidSignaturesAreSkipped() {
        val bad = page.copy(signatures = listOf(
            PlacedSignature("s1", listOf(0.6, 0.8, 0.9, 0.9)), PlacedSignature("gone", listOf(0.1, 0.1, 0.2, 0.2)),
            PlacedSignature("s1", listOf(0.9, 0.8, 0.6, 0.9)), PlacedSignature("s1", listOf(0.0, 0.0, 2.0, 1.0)), PlacedSignature("s1", listOf(0.1)),
        ))
        assertThat(resolveSignatures(bad, listOf(sig)).map { it.first.box }).containsExactly(listOf(0.6, 0.8, 0.9, 0.9))
        assertThat(resolveSignatures(bad, emptyList())).isEmpty()
    }
}
