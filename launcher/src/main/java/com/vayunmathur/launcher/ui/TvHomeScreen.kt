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
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.launcher.ui.components.TvReorderHint

/**
 * The TV home: an art-forward, full-bleed dark home inside overscan padding.
 *
 * Structure, top to bottom — every row sits on the same six-column grid, so
 * D-pad Up/Down keeps the column and Left/Right never wrap:
 * 1. Header: date/Home on the left, clock and a focusable Wi-Fi chip right.
 * 2. Hint slot (always composed): first-run/edit instructions, then quiet.
 * 3. "Apps": every home app as 16:9 banners, six per row, scrolling
 *    vertically when there are more than two rows — nothing is truncated.
 * 4. "Inputs" (only when the TV reports HDMI inputs): wide input chips.
 * 5. "More": App Store, Add app, Reorder/Done, Settings, and — while this
 *    is not the default home — Make default home, as first-class tiles.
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
) {
    Box(
        modifier = Modifier.fillMaxSize().background(TvHomeBackground),
    ) {
        BackHandler(enabled = state.editingKey != null) { onCloseEditMenu() }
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
            TvReorderHint(
                moving = state.movingKey != null,
                armed = state.reorderArmed,
                editHintSeen = state.editHintSeen,
            )
            if (state.loading && state.rowApps.isEmpty()) {
                Text(
                    text = "Loading apps…",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xB8FFFFFF),
                )
            } else if (state.rowApps.isEmpty()) {
                TvRowTitle(text = "Apps")
                Text(
                    text = "No apps yet. Add one from More below.",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xB8FFFFFF),
                )
            } else {
                TvRowTitle(text = "Apps")
                TvAppGrid(
                    state = state,
                    onPressTile = onPressTile,
                    onOpenEditMenu = onOpenEditMenu,
                    onMoveKey = onMoveKey,
                    onFocusTile = onFocusTile,
                )
            }
            if (state.hdmiInputs.isNotEmpty()) {
                TvRowTitle(text = "Inputs")
                TvInputsRow(inputs = state.hdmiInputs, onOpenInput = onOpenInput)
            }
            TvRowTitle(text = "More")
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
    }
}

@Composable
private fun TvRowTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = Color.White,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** Dark Material background: near-black with a faint warm lift at the top. */
private val TvHomeBackground = Brush.verticalGradient(
    colors = listOf(
        Color(0xFF141318),
        Color(0xFF0B0B0F),
        Color(0xFF060607),
    ),
)

