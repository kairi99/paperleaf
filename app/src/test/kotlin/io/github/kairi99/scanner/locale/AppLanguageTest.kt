// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.locale

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class AppLanguageTest {
    @Test fun spanishAnyRegionMeansSpanish() {
        assertThat(chooseAppLanguage("es-EC", null)).isEqualTo("es")
        assertThat(chooseAppLanguage("es-419", null)).isEqualTo("es")
        assertThat(chooseAppLanguage("es-US", null)).isEqualTo("es")
        assertThat(chooseAppLanguage("es", null)).isEqualTo("es")
    }

    @Test fun englishAnyRegionMeansEnglish() {
        assertThat(chooseAppLanguage("en-GB", null)).isEqualTo("en")
        assertThat(chooseAppLanguage("en", null)).isEqualTo("en")
    }

    @Test fun frenchFirstMeansEnglish() {
        assertThat(chooseAppLanguage("fr-FR", null)).isEqualTo("en")
    }

    @Test fun appSettingWins() {
        assertThat(chooseAppLanguage("en-US", "es")).isEqualTo("es")
        assertThat(chooseAppLanguage("es-MX", "en-GB")).isEqualTo("en")
    }

    @Test fun emptyLanguageMeansEnglish() {
        assertThat(chooseAppLanguage("", null)).isEqualTo("en")
        assertThat(chooseAppLanguage("", "")).isEqualTo("en")
    }

    @Test fun unsupportedOrEmptyAppSettingFallsBackToFirstSystemLanguage() {
        assertThat(chooseAppLanguage("es-MX", "fr")).isEqualTo("es")
        assertThat(chooseAppLanguage("es-MX", "")).isEqualTo("es")
        assertThat(chooseAppLanguage("fr-FR", "de")).isEqualTo("en")
    }

    @Test fun underscoreAndCaseAreAccepted() {
        assertThat(chooseAppLanguage("ES_mx", null)).isEqualTo("es")
        assertThat(chooseAppLanguage("fr", "ES-419")).isEqualTo("es")
    }
}
