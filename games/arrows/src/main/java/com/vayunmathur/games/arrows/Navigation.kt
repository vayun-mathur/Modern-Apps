package com.vayunmathur.games.arrows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.arrows.platform.ArrowsViewModel
import com.vayunmathur.games.arrows.ui.ArrowsGamePage
import com.vayunmathur.games.arrows.ui.SettingsPage
import com.vayunmathur.library.ui.AchievementNotification
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.GameCenterScreen
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.GameHubComposeHook
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.library.ui.R as UiR

@Composable
fun Navigation(viewModel: ArrowsViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.Game)
    // Launching from App Info's settings cog deep-links straight to Settings.
    backStack.OpenSettingsIfRequested(Route.Settings)
    val achievementsManager by viewModel.achievementsManagerFlow.collectAsState()
    val newAchievement by viewModel.newAchievement.collectAsState()
    GameHubComposeHook("arrows", achievementsManager)
    Box(Modifier.fillMaxSize()) {
        MainNavigation(backStack) {
            entry<Route.Game>(metadata = FullscreenPage()) { ArrowsGamePage(backStack, viewModel) }
            entry<Route.GameCenter> {
                val manager = achievementsManager
                if (manager != null) {
                    GameCenterScreen(
                        manager = manager,
                        onBack = { backStack.pop() },
                    )
                } else {
                    AppScaffold(
                        title = stringResource(UiR.string.title_game_center),
                        onNavigateBack = { backStack.pop() },
                        isRefreshing = true,
                        refreshEnabled = false,
                    ) {}
                }
            }
            entry<Route.Settings> {
                SettingsPage(viewModel = viewModel, onBack = { backStack.pop() })
            }
        }
        newAchievement?.let {
            AchievementNotification(it) { viewModel.dismissAchievementNotification() }
        }
    }
}
