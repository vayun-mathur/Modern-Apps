package com.vayunmathur.games.minesweeper

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.vayunmathur.games.minesweeper.platform.MinesweeperViewModel
import com.vayunmathur.games.minesweeper.ui.GameScreen
import com.vayunmathur.games.minesweeper.ui.HomeScreen
import com.vayunmathur.library.ui.AchievementNotification
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.GameCenterScreen
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.GameHubComposeHook
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.library.ui.R as UiR

@Composable
fun Navigation(viewModel: MinesweeperViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.Home)
    val achievementsManager by viewModel.achievementsManager.collectAsState()
    val newAchievement = achievementsManager?.newAchievement?.collectAsState()?.value
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveInProgress() }
    achievementsManager?.let { GameHubComposeHook("minesweeper", it) }
    Box(Modifier.fillMaxSize()) {
        MainNavigation(backStack) {
            entry<Route.Home> { HomeScreen(backStack, viewModel) }
            entry<Route.Game>(metadata = FullscreenPage()) { GameScreen(backStack, viewModel, it.config) }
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
        }
        newAchievement?.let {
            AchievementNotification(it) { viewModel.dismissAchievementNotification() }
        }
    }
}
