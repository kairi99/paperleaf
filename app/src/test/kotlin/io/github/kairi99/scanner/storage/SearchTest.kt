// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class SearchTest {
    @Test fun searchIgnoresCaseAndAccents() {
        assertThat(matchesSearch("Recibó", "recibo")).isTrue()
        assertThat(matchesSearch("acta notarial", "ACTA")).isTrue()
        assertThat(matchesSearch("Rental", "xyz")).isFalse()
    }

    @Test fun blankQueryMatchesAll() {
        assertThat(matchesSearch("anything", "")).isTrue()
        assertThat(matchesSearch("anything", "   ")).isTrue()
    }
}
