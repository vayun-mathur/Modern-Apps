package com.vayunmathur.games.solitaire

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.games.solitaire.platform.SolitaireViewModel
import com.vayunmathur.games.solitaire.platform.dismissAchievementNotification
import com.vayunmathur.games.solitaire.platform.saveInProgress
import com.vayunmathur.games.solitaire.platform.setCardColorScheme
import com.vayunmathur.games.solitaire.ui.GameScreen
import com.vayunmathur.games.solitaire.ui.HomeScreen
import com.vayunmathur.games.solitaire.ui.LocalCardColorScheme
import com.vayunmathur.games.solitaire.ui.SettingsScreen
import com.vayunmathur.library.ui.AchievementNotification
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.GameCenterScreen
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.GameHubComposeHook
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

@Composable
fun Navigation(viewModel: SolitaireViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.Home)
    val achievementsManager by viewModel.achievementsManager.collectAsState()
    val newAchievement = achievementsManager?.newAchievement?.collectAsState()?.value
    val cardColorScheme by viewModel.cardColorScheme.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) viewModel.saveInProgress()
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    achievementsManager?.let { GameHubComposeHook("solitaire", it) }
    CompositionLocalProvider(LocalCardColorScheme provides cardColorScheme) {
        Box(Modifier.fillMaxSize()) {
            MainNavigation(backStack) {
                entry<Route.Home> { HomeScreen(backStack, viewModel) }
                entry<Route.Game>(metadata = FullscreenPage()) { GameScreen(backStack, viewModel, it.mode) }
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
                        ) {}
                    }
                }
                entry<Route.Settings> {
                    SettingsScreen(
                        cardColorScheme = cardColorScheme,
                        onCardColorSchemeChange = { viewModel.setCardColorScheme(it) },
                        onBack = { backStack.pop() },
                    )
                }
            }
            newAchievement?.let { AchievementNotification(it) { viewModel.dismissAchievementNotification() } }
        }
    }
}
