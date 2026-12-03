// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.edit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.kairi99.scanner.R
import io.github.kairi99.scanner.storage.CardSide
import io.github.kairi99.scanner.ui.components.SecondaryButton
import io.github.kairi99.scanner.ui.theme.Clear
import io.github.kairi99.scanner.ui.theme.ClearShapes
import io.github.kairi99.scanner.ui.theme.ClearSpacing

/** "Front" or "Back" for an ID card page. Crop and Retake use it too, so it only reports the choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SideChoiceSheet(onPick: (CardSide) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, shape = ClearShapes.Sheet, containerColor = Clear.colors.sheet) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = ClearSpacing.l, end = ClearSpacing.l, bottom = ClearSpacing.l),
            verticalArrangement = Arrangement.spacedBy(ClearSpacing.s),
        ) {
            SecondaryButton(stringResource(R.string.edit_side_front), { onPick(CardSide.FRONT) }, Modifier.fillMaxWidth())
            SecondaryButton(stringResource(R.string.edit_side_back), { onPick(CardSide.BACK) }, Modifier.fillMaxWidth())
        }
    }
}
