// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.imaging.render

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import kotlin.math.abs

class CardLayoutTest {
    @Test fun cardLayoutFitsA4AndLetter() {
        for (paper in PaperSize.values()) {
            val l = cardPageLayout(paper)
            val margin = 10.0 / 25.4 * CARD_PAGE_DPI
            for (b in listOf(l.front, l.back)) {
                assertThat(b.x).isGreaterThanOrEqualTo(margin.toInt()); assertThat(b.y).isGreaterThanOrEqualTo(margin.toInt())
                assertThat(b.x + b.width).isLessThanOrEqualTo(l.pageWidth - margin.toInt())
                assertThat(b.y + b.height).isLessThanOrEqualTo(l.pageHeight - margin.toInt())
                assertThat(abs(b.width.toDouble() / b.height / (CARD_WIDTH_MM / CARD_HEIGHT_MM) - 1)).isLessThan(0.01)
                assertThat(abs(b.x * 2 + b.width - l.pageWidth)).isLessThanOrEqualTo(1) // centred
            }
            assertThat(l.back.y).isGreaterThan(l.front.y + l.front.height)
            assertThat(abs((l.back.y - l.front.y - l.front.height) - 20.0 / 25.4 * CARD_PAGE_DPI)).isLessThanOrEqualTo(1.0)
            assertThat(abs(l.front.y - (l.pageHeight - l.back.y - l.back.height))).isLessThanOrEqualTo(1)
        }
    }

    @Test fun paperSizeForRegion() {
        for (c in listOf("US", "CA", "MX")) assertThat(paperSizeForRegion(c)).isEqualTo(PaperSize.LETTER)
        for (c in listOf("ES", "GB", "")) assertThat(paperSizeForRegion(c)).isEqualTo(PaperSize.A4)
    }
}
