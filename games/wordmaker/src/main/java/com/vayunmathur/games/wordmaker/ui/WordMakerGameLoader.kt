package com.vayunmathur.games.wordmaker.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.games.wordmaker.Route
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.games.wordmaker.platform.WordMakerViewModel
import com.vayunmathur.games.wordmaker.rememberAchievementsManager
import com.vayunmathur.games.wordmaker.ui.components.WordMakerModeChooser
import com.vayunmathur.library.ui.AchievementNotification
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.util.NavBackStack

@Composable
fun WordMakerGameLoader(
    backStack: NavBackStack<Route>,
    viewModel: WordMakerViewModel,
) {
    val currentLevel by viewModel.currentLevel.collectAsState()
    val crosswordData by viewModel.crosswordData.collectAsState()
    val error by viewModel.error.collectAsState()
    val gameMode by viewModel.gameMode.collectAsState()

    val achievementsManager = rememberAchievementsManager(viewModel.levelDataStore)
    val newAchievementState = achievementsManager?.newAchievement?.collectAsState()

    LaunchedEffect(achievementsManager) {
        achievementsManager?.checkExistingAchievements()
    }

    val currentError = error
    val currentCrossword = crosswordData

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            // The competitive lobby is Route.CompetitiveLobby, swapped with
            // this board destination by Navigation's route sync; the arms
            // below are this destination's own loading/error/content.
            // Inside the normal scaffold (mode chooser, settings) with a Retry button, rather
            // than a bare line of text the player could not get away from.
            currentError != null -> {
                WordMakerLoadError(
                    message = currentError,
                    gameMode = gameMode,
                    levelNumber = currentLevel,
                    onSelectMode = viewModel::setGameMode,
                    onRetry = viewModel::retryLoad,
                    onOpenGameCenter = { backStack.add(Route.GameCenter) },
                    onOpenSettings = { backStack.add(Route.Settings) },
                )
            }

            achievementsManager != null && currentCrossword != null -> {
                WordGamePage(
                    crosswordData = currentCrossword,
                    currentLevel = currentLevel,
                    viewModel = viewModel,
                    achievementsManager = achievementsManager,
                    onOpenGameCenter = { backStack.add(Route.GameCenter) },
                    onOpenSettings = { backStack.add(Route.Settings) },
                )
            }

            else -> {
                WordMakerLoadingScaffold(
                    gameMode = gameMode,
                    levelNumber = currentLevel,
                    onSelectMode = viewModel::setGameMode,
                    onOpenGameCenter = { backStack.add(Route.GameCenter) },
                    onOpenSettings = { backStack.add(Route.Settings) },
                )
            }
        }

        val newAchievement = newAchievementState?.value
        if (achievementsManager != null && newAchievement != null) {
            AchievementNotification(newAchievement) {
                achievementsManager.dismissNotification()
            }
        }
    }
}

@Composable
internal fun WordMakerLoadingScaffold(
    gameMode: GameMode,
    levelNumber: Int? = null,
    onSelectMode: (GameMode) -> Unit,
    onOpenGameCenter: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    AppScaffold(
        modifier = Modifier.fillMaxSize(),
        title = {
            WordMakerModeChooser(
                selected = gameMode,
                onSelected = onSelectMode,
                levelNumber = levelNumber,
            )
        },
        actions = {
            GameTopBarActions(
                onOpenGameCenter = onOpenGameCenter,
                onOpenSettings = onOpenSettings,
            )
        },
        alignment = AppBarAlignment.Center,
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.loading))
        }
    }
}
