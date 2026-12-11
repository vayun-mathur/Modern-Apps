package com.vayunmathur.games.nonogram

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.nonogram.platform.NonogramViewModel
import com.vayunmathur.games.nonogram.ui.NonogramGamePage
import com.vayunmathur.games.nonogram.ui.SettingsPage
import com.vayunmathur.library.ui.AchievementNotification
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.GameCenterScreen
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.GameHubComposeHook
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberNavBackStack

@Composable
fun Navigation(viewModel: NonogramViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.Game)
    // Launching from App Info's settings cog deep-links straight to Settings.
    backStack.OpenSettingsIfRequested(Route.Settings)
    val achievementsManager by viewModel.achievementsManager.collectAsState()
    val newAchievement = achievementsManager?.newAchievement?.collectAsState()?.value
    achievementsManager?.let { GameHubComposeHook("nonogram", it) }
    Box(Modifier.fillMaxSize()) {
        MainNavigation(backStack) {
            entry<Route.Game>(metadata = FullscreenPage()) { NonogramGamePage(backStack, viewModel) }
            entry<Route.GameCenter> {
                val manager = achievementsManager
                if (manager != null) {
                    GameCenterScreen(
                        manager = manager,
                        onBack = { backStack.pop() },
                    )
                } else {
                    AppScaffold(
                        title = stringResource(R.string.app_name),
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
