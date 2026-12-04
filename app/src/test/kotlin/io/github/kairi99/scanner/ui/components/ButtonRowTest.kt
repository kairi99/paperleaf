// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ButtonRowTest {
    @Test fun fitsWhenBothLabelsAreShort() = assertTrue(fitsSideBySide(328, 136, 8, 100, 90))
    @Test fun stacksWhenSecondaryLabelIsWiderThanItsSlot() = assertFalse(fitsSideBySide(328, 136, 8, 150, 90))
    @Test fun stacksWhenPrimaryLabelIsWiderThanTheRest() = assertFalse(fitsSideBySide(328, 136, 8, 100, 190))
    // English Export sheet at 360 dp: 100 dp slot; "Share" button = 16+24 icon+8+46 text+16 = 110 dp (86 when the icon was counted as 0).
    @Test fun stacksEnglishShareButtonWithIcon() = assertFalse(fitsSideBySide(328, 100, 8, 110, 150))
    @Test fun wouldHaveFitWithoutTheIconWidth() = assertTrue(fitsSideBySide(328, 100, 8, 86, 150))
}
