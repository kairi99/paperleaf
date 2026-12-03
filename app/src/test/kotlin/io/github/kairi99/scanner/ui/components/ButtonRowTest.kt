// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ButtonRowTest {
    @Test fun fitsWhenBothLabelsAreShort() = assertTrue(fitsSideBySide(328, 136, 8, 100, 90))
    @Test fun stacksWhenSecondaryLabelIsWiderThanItsSlot() = assertFalse(fitsSideBySide(328, 136, 8, 150, 90))
    @Test fun stacksWhenPrimaryLabelIsWiderThanTheRest() = assertFalse(fitsSideBySide(328, 136, 8, 100, 190))
}
