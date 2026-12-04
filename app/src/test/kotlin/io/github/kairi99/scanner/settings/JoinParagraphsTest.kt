// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.settings

import org.assertj.core.api.Assertions.assertThat
import java.io.File
import org.junit.Test

class JoinParagraphsTest {
    @Test fun joinsWrappedLinesAndKeepsStructure() {
        val text = "Commit:\nabc123 is the\nrelease.\n\nNext para\n- item one\n- item two\n| a | b |\n  indented\nafter"
        assertThat(joinParagraphs(text)).isEqualTo(
            "Commit: abc123 is the release.\n\nNext para\n- item one\n- item two\n| a | b |\nindented\nafter",
        )
    }

    @Test fun keyValueBlocksLoseIndentationAndJoinContinuations() {
        val text = File("src/main/res/raw/notice.txt").readText().lines().let { l ->
            val i = l.indexOfFirst { it.contains("Segmentation model (app/") }
            l.subList(i, i + 11).joinToString("\n")
        }
        val out = joinParagraphs(text).lines()
        assertThat(out).contains("Source:    https://github.com/pynicolas/fairscan-segmentation-model", "Release:   v1.2.0 (fairscan-segmentation-model.tflite, 4921040 bytes)")
        assertThat(out.none { it.startsWith(" ") }).isTrue()
        assertThat(out.single { it.startsWith("Licence:") }).startsWith("Licence:   GNU GPLv3. The repository README says").contains("is the training script, not the model.)")
        assertThat(out.single { it.startsWith("Copyright:") }).isEqualTo("Copyright: none stated for the model file itself")
    }
}
