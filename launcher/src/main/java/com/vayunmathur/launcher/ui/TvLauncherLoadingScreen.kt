package com.vayunmathur.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.vayunmathur.launcher.platform.TvHomeState
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `TvRoute.Loading`: preserves the dark TV home gradient,
 * clock/network header, and disabled utility row while showing the scaffold refresh
 * indicator over an empty app-grid area (no empty-state copy or skeleton boxes).
 */
@Composable
fun TvLauncherLoadingScreen(
    onOpenNetworkSettings: () -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvHomeBackground),
    ) {
        AppScaffold(
            topBar = {},
            containerColor = Color.Transparent,
            isRefreshing = true,
            refreshEnabled = false,
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(
                        horizontal = TvHomeDesign.OverscanHorizontal,
                        vertical = TvHomeDesign.OverscanVertical,
                    ),
                verticalArrangement = Arrangement.spacedBy(TvHomeDesign.RowGap),
            ) {
                TvClockHeader(onOpenNetworkSettings = onOpenNetworkSettings)
                TvActionsRow(
                    state = TvHomeState(loading = true),
                    onOpenAppStore = {},
                    onOpenAddMenu = {},
                    onToggleReorder = {},
                    onOpenSettings = {},
                    onRequestHomeRole = {},
                )
            }
        }
    }
}
