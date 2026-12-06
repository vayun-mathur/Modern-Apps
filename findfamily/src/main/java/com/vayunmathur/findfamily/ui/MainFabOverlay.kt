package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.ui.ColorScheme
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.MaterialTheme

/**
 * History FAB over the map. It replaces the former add (plus) FAB menu:
 * with a person selected in present mode it enters that person's history
 * (the scrubber then renders in the bottom panel). With no person
 * selected, or already in history mode, no FAB is shown.
 */
@Composable
internal fun BoxScope.MainFabOverlay(
    state: MainPageUiState,
    actions: MainPageActions,
    peekHeight: Dp,
    sheetLiftPx: () -> Int,
    fabContainerColor: Color,
    fabContentColor: Color,
    lightScheme: ColorScheme,
    inPreview: Boolean,
) {
    if (state.selectedUserId == null || !state.isShowingPresent) return
    // FAB floats just above the sheet peek, lifting as the sheet expands.
    // Wrapped in the light scheme so it reads correctly over the light map.
    Box(
        Modifier.align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = peekHeight + 16.dp)
            .offset { IntOffset(0, sheetLiftPx()) }
    ) {
        MaterialTheme(colorScheme = lightScheme) {
            FloatingActionButton(
                onClick = { actions.showHistory() },
                containerColor = fabContainerColor,
                contentColor = fabContentColor
            ) {
                IconHistory(tint = fabContentColor)
            }
        }
    }
}
