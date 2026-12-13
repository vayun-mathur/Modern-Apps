package com.vayunmathur.games.hub.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.domain.KnownGame
import com.vayunmathur.games.hub.domain.KnownGames
import com.vayunmathur.games.hub.util.GamesListActions
import com.vayunmathur.games.hub.util.GamesListUiState
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel

/** Binds [GameHubViewModel] to the stateless [GamesListScreen]. */
@Composable
fun GamesListPage(
    viewModel: GameHubViewModel,
    onGameClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    ownsGameMorphKeys: Boolean = true
) {
    val games by viewModel.gamesFlow.collectAsStateWithLifecycle()
    val allAchievements by viewModel.allAchievementsFlow.collectAsStateWithLifecycle()
    val dailyStreaks by viewModel.dailyStreaksFlow.collectAsStateWithLifecycle()

    val packageNames = remember(games) { games.mapTo(mutableSetOf()) { it.packageName } }
    val iconCache = rememberGameIcons(packageNames)

    // Checked off the main thread and again on every resume (see rememberInstalledGameIds).
    // Until the first check lands, registered games count as installed - they were when they
    // registered - so cards do not flash "Not installed"; Play re-checks at tap time anyway.
    val initialInstalledGameIds by viewModel.initialInstalledGameIds.collectAsStateWithLifecycle()
    val packagesByGameId = remember(games) { games.associate { it.gameId to it.packageName } }
    // Also check the first-party catalog so the empty first-run state can say Play vs Install.
    val candidates = remember(packagesByGameId) {
        KnownGames.all.associate { it.gameId to it.packageName } + packagesByGameId
    }
    val installedGameIds =
        rememberInstalledGameIds(candidates)
            ?: initialInstalledGameIds?.let { initial ->
                candidates.keys.filterTo(mutableSetOf()) { gameId ->
                    val known = KnownGames.find(gameId)
                    if (known != null && known.packageName == candidates[gameId]) {
                        gameId in initial
                    } else {
                        gameId in packagesByGameId
                    }
                }
            }
            ?: packagesByGameId.keys
    val openGame = rememberGameOpener()

    val achievementProgressByGame = remember(allAchievements) {
        allAchievements.groupBy { it.gameId }.mapValues { (_, list) -> list.count { it.isUnlocked } to list.size }
    }

    GamesListScreen(
        state = GamesListUiState(
            games = games,
            achievementProgressByGame = achievementProgressByGame,
            dailyStreakByGame = dailyStreaks,
            installedGameIds = installedGameIds,
        ),
        actions = object : GamesListActions {
            override fun openGame(gameId: String) = onGameClick(gameId)
            override fun playGame(game: HubGameEntity) = openGame(game.packageName, game.displayName)
            override fun openSuggestedGame(game: KnownGame) = openGame(game.packageName, game.displayName)
        },
        iconFor = { game -> iconCache[game.packageName] },
        ownsGameMorphKeys = ownsGameMorphKeys,
        modifier = modifier,
    )
}
