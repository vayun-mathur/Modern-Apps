package com.vayunmathur.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * The TV home: an art-forward, full-bleed dark home inside overscan padding.
 *
 * Structure, top to bottom — every row sits on the same six-column grid, so
 * D-pad Up/Down keeps the column and Left/Right never wrap:
 * 1. Header: date on the left, clock and a focusable Wi-Fi chip right.
 * 2. Every app as 16:9 banners, six per row, scrolling vertically when
 *    there are more than two rows — nothing is truncated.
 * 3. HDMI input chips, only when the TV reports inputs.
 * 4. Utility tiles: App Store, Add app, Reorder/Done, Settings, and —
 *    while this is not the default home — Make default home.
 *
 * A subtle top scrim sits over the background gradient so the header stays
 * readable; the banners carry the colour. The edit menu and add picker stay
 * overlays here so D-pad focus never leaves this focus tree while editing.
 * Back order is unchanged: edit menu → cancel hold → disarm reorder → no-op.
 */
@Composable
fun TvHomeScreen(
    state: com.vayunmathur.launcher.platform.TvHomeState,
    onPressTile: (String) -> Unit,
    onOpenAppStore: () -> Unit,
    onOpenInput: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onOpenEditMenu: (String) -> Unit,
    onCloseEditMenu: () -> Unit,
    onStartMove: (String) -> Unit,
    onCancelMove: () -> Unit,
    onToggleReorder: () -> Unit,
    onDisarmReorder: () -> Unit,
    onMoveKey: (String, Int) -> Unit,
    onRemoveTile: (String) -> Unit,
    onOpenAddMenu: (Int) -> Unit,
    onPickAddCandidate: (String) -> Unit,
    onUninstallOrInfo: (String) -> Unit,
    onRequestHomeRole: () -> Unit,
    onFocusTile: (String) -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onPickSearchResult: (String) -> Unit = {},
    onCloseSearch: () -> Unit = {},
) {
    Box(
        modifier = Modifier.fillMaxSize().background(TvHomeBackground),
    ) {
        BackHandler(enabled = state.showSearch) { onCloseSearch() }
        BackHandler(enabled = !state.showSearch && state.editingKey != null) { onCloseEditMenu() }
        BackHandler(enabled = state.editingKey == null && state.movingKey != null) {
            onCancelMove()
        }
        BackHandler(
            enabled = state.editingKey == null && state.movingKey == null && state.reorderArmed,
        ) {
            onDisarmReorder()
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = TvHomeDesign.OverscanHorizontal,
                    vertical = TvHomeDesign.OverscanVertical,
                ),
            verticalArrangement = Arrangement.spacedBy(TvHomeDesign.RowGap),
        ) {
            TvClockHeader(onOpenNetworkSettings = onOpenNetworkSettings)
            if (state.rowApps.isNotEmpty()) {
                TvAppGrid(
                    state = state,
                    onPressTile = onPressTile,
                    onOpenEditMenu = onOpenEditMenu,
                    onMoveKey = onMoveKey,
                    onFocusTile = onFocusTile,
                )
            }
            if (state.hdmiInputs.isNotEmpty()) {
                TvInputsRow(inputs = state.hdmiInputs, onOpenInput = onOpenInput)
            }
            TvActionsRow(
                state = state,
                onOpenAppStore = onOpenAppStore,
                onOpenAddMenu = { onOpenAddMenu(-1) },
                onToggleReorder = onToggleReorder,
                onOpenSettings = onOpenSettings,
                onRequestHomeRole = onRequestHomeRole,
            )
        }
        TvEditMenu(
            state = state,
            onDismiss = onCloseEditMenu,
            onStartMove = onStartMove,
            onReplace = { onOpenAddMenu(state.rowApps.indexOfFirst { it.packageName == state.editingKey }) },
            onRemove = { state.editingKey?.let(onRemoveTile) },
            onUninstallOrInfo = { state.editingKey?.let(onUninstallOrInfo) },
            onPickAddCandidate = onPickAddCandidate,
            onCloseAddMenu = onCloseEditMenu,
        )
        TvSearchDialog(
            state = state,
            onQueryChange = onSearchQueryChange,
            onPickApp = onPickSearchResult,
            onDismiss = onCloseSearch,
        )
    }
}

/** Dark Material background: near-black with a faint warm lift at the top. */
internal val TvHomeBackground = Brush.verticalGradient(
    colors = listOf(
        Color(0xFF141318),
        Color(0xFF0B0B0F),
        Color(0xFF060607),
    ),
)
