// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.capture

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test

class CaptureMathTest {
    private fun decodedPixels(w: Int, h: Int, s: Int) = ((w + s - 1) / s).toLong() * ((h + s - 1) / s)

    @Test fun twelveMegapixelPhotoIsReducedToUnderTwo() {
        val s = chooseInSampleSize(4000, 3000, 2_000_000)
        assertThat(s).isEqualTo(4) // 2 would give 3 MP
        assertThat(decodedPixels(4000, 3000, s)).isLessThanOrEqualTo(2_000_000)
    }

    @Test fun smallPhotoIsNotReduced() {
        assertThat(chooseInSampleSize(1600, 1200, 2_000_000)).isEqualTo(1)
        assertThat(chooseInSampleSize(2000, 1000, 2_000_000)).isEqualTo(1) // exactly at the limit
    }

    @Test fun resultIsAPowerOfTwoThatFitsAndIsTheSmallest() {
        for ((w, h) in listOf(4000 to 3000, 12000 to 500, 500 to 12000, 9000 to 9000, 20000 to 1, 1 to 20000, 3001 to 2999)) {
            val s = chooseInSampleSize(w, h, 2_000_000)
            assertThat(Integer.bitCount(s)).describedAs("$w x $h").isEqualTo(1)
            assertThat(decodedPixels(w, h, s)).describedAs("$w x $h").isLessThanOrEqualTo(2_000_000)
            if (s > 1) assertThat(decodedPixels(w, h, s / 2)).describedAs("$w x $h").isGreaterThan(2_000_000)
        }
    }

    @Test fun veryWideAndTallPhotosAreReducedByAreaNotByLongSide() {
        assertThat(chooseInSampleSize(16000, 1000, 2_000_000)).isEqualTo(4) // 16 MP -> 1 MP
        assertThat(chooseInSampleSize(1000, 16000, 2_000_000)).isEqualTo(4)
    }

    @Test fun rejectsNonsenseSizes() {
        assertThatThrownBy { chooseInSampleSize(0, 100, 1000) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { chooseInSampleSize(100, -1, 1000) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { chooseInSampleSize(100, 100, 0) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test fun exifOrientationMapsToRotation() {
        assertThat(exifOrientation(1)).isEqualTo(ExifOrientation(0, false))
        assertThat(exifOrientation(6)).isEqualTo(ExifOrientation(90, false))
        assertThat(exifOrientation(3)).isEqualTo(ExifOrientation(180, false))
        assertThat(exifOrientation(8)).isEqualTo(ExifOrientation(270, false))
    }

    @Test fun mirroredOrientationsKeepOnlyTheRotation() {
        assertThat(exifOrientation(2)).isEqualTo(ExifOrientation(0, true))
        assertThat(exifOrientation(4)).isEqualTo(ExifOrientation(180, true))
        assertThat(exifOrientation(5)).isEqualTo(ExifOrientation(270, true))
        assertThat(exifOrientation(7)).isEqualTo(ExifOrientation(90, true))
    }

    @Test fun missingOrUnknownOrientationIsZero() {
        for (tag in listOf(0, 9, -1, 100)) assertThat(exifOrientation(tag)).isEqualTo(ExifOrientation(0, false))
    }
}
