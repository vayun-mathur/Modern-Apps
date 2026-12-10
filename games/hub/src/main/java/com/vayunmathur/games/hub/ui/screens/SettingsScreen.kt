package com.vayunmathur.games.hub.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.hub.MainRoute
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.library.util.NavBackStack

@Composable
fun SettingsScreen(
    viewModel: GameHubViewModel,
    backStack: NavBackStack<MainRoute>,
    modifier: Modifier = Modifier
) {
    SettingsPage(
        title = stringResource(UiR.string.settings),
        modifier = modifier,
        onNavigateBack = { backStack.pop() },
    ) {
        Section(stringResource(R.string.data)) {
            DestructiveAction(
                title = stringResource(R.string.clear_cache),
                confirmMessage = stringResource(R.string.this_will_delete_all_cached_games_achiev),
                confirmLabel = stringResource(UiR.string.clear),
                onConfirm = { viewModel.clearAllData() },
            )
        }
    }
}
