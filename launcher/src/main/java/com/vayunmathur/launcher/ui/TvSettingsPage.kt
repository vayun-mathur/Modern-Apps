package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.launcher.platform.TvHomeViewModel
import com.vayunmathur.library.util.NavBackStack

/** Stateful half of [TvSettingsScreen]: state off the ViewModel, navigation off the back stack. */
@Composable
fun TvSettingsPage(
    viewModel: TvHomeViewModel,
    backStack: NavBackStack<TvRoute>,
) {
    val state by viewModel.home.collectAsState()
    val context = LocalContext.current
    TvSettingsScreen(
        state = state,
        onBack = { backStack.pop() },
        onShowLabelsChange = viewModel::setShowLabels,
        onOpenSystemSettings = viewModel::openSettings,
        onOpenNetworkSettings = viewModel::openNetworkSettings,
        onRequestHomeRole = remember(viewModel, context) {
            { viewModel.requestHomeRole(context as android.app.Activity) }
        },
        onArmReorder = {
            if (!state.reorderArmed) viewModel.toggleReorder()
            backStack.pop()
        },
        onOpenAddMenu = {
            backStack.pop()
            viewModel.openAddMenu()
        },
    )
}
