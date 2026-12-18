package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.launcher.platform.TvHomeViewModel

/** The stateful half of the TV home screen: state and actions off the ViewModel. */
@Composable
fun TvHomePage(
    viewModel: TvHomeViewModel,
) {
    val state by viewModel.home.collectAsState()
    val context = LocalContext.current

    TvHomeScreen(
        state = state,
        onPressTile = viewModel::pressTile,
        onOpenAppStore = viewModel::openAppStore,
        onOpenInput = viewModel::openInput,
        onOpenSettings = viewModel::openSettings,
        onOpenNetworkSettings = viewModel::openNetworkSettings,
        onOpenEditMenu = viewModel::openEditMenu,
        onCloseEditMenu = viewModel::closeEditMenu,
        onStartMove = viewModel::startMove,
        onCancelMove = viewModel::cancelMove,
        onToggleReorder = viewModel::toggleReorder,
        onDisarmReorder = viewModel::disarmReorder,
        onMoveKey = viewModel::moveKey,
        onRemoveTile = viewModel::removeTile,
        onOpenAddMenu = viewModel::openAddMenu,
        onPickAddCandidate = viewModel::pickAddCandidate,
        onUninstallOrInfo = viewModel::uninstallOrInfo,
        onFocusTile = viewModel::noteFocus,
        onSearchQueryChange = viewModel::updateSearchQuery,
        onPickSearchResult = viewModel::openSearchResult,
        onCloseSearch = viewModel::closeSearch,
        onRequestHomeRole = remember(viewModel, context) {
            { context.findActivity()?.let { viewModel.requestHomeRole(it) } }
        },
    )
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
