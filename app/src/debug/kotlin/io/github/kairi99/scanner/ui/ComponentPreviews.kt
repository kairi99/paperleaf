// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.kairi99.scanner.ui.components.ClearIcons
import io.github.kairi99.scanner.ui.components.GroupedList
import io.github.kairi99.scanner.ui.components.GroupedListRow
import io.github.kairi99.scanner.ui.components.IconButton48
import io.github.kairi99.scanner.ui.components.PrimaryButton
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.components.SegmentedControl
import io.github.kairi99.scanner.ui.components.StatusPill
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.PaperleafTheme

@Composable
private fun Gallery(dark: Boolean) = PaperleafTheme(dark) {
    Column(Modifier.background(Clear.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PrimaryButton("Scan", {}, Modifier.padding(0.dp), icon = ClearIcons.Scan)
        SecondaryButton("Import photos", {})
        PrimaryButton("Disabled", {}, enabled = false)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton48(ClearIcons.Close, "Close", {})
            IconButton48(ClearIcons.FlashOn, "Flash on", {}, selected = true)
            IconButton48(ClearIcons.FlashOff, "Flash off", {}, selected = false)
            IconButton48(ClearIcons.Back, "Back", {})
            IconButton48(ClearIcons.Check, "Done", {}, enabled = false)
        }
        SegmentedControl(listOf("Document", "ID card"), 0, {})
        SegmentedControl(listOf("Auto", "Manual"), 1, {}, onCamera = true)
        StatusPill("Hold steady")
        GroupedList {
            GroupedListRow("Rental agreement", {}, subtitle = "3 pages · 28 Nov")
            GroupedListRow("Pharmacy receipt", {}, subtitle = "1 page · 26 Nov", showDivider = true)
        }
    }
}

@Preview(name = "light", widthDp = 360) @Composable private fun Light() = Gallery(false)
@Preview(name = "dark", widthDp = 360) @Composable private fun Dark() = Gallery(true)
@Preview(name = "light 200%", widthDp = 360, fontScale = 2f) @Composable private fun Light200() = Gallery(false)
@Preview(name = "dark 200%", widthDp = 360, fontScale = 2f) @Composable private fun Dark200() = Gallery(true)
