package com.vayunmathur.games.pipes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.games.pipes.Route
import com.vayunmathur.games.pipes.domain.BoardStatus
import com.vayunmathur.games.pipes.platform.GameBoardUiState
import com.vayunmathur.games.pipes.platform.PipesGameState
import com.vayunmathur.games.pipes.platform.PipesViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.util.NavBackStack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameScreen(
    backStack: NavBackStack<Route>,
    viewModel: PipesViewModel,
    packIndex: Int,
    levelIndex: Int,
) {
    val packs by viewModel.packs.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val packStats by viewModel.levelStats.collectAsState()
    val dailyStats by viewModel.dailyStats.collectAsState()
    val dailyPack by viewModel.dailyPack.collectAsState()
    val colorblind by viewModel.colorblind.collectAsState()
    val isDaily = packIndex == PipesViewModel.DAILY_PACK_INDEX
    // A restored back stack can carry a pack index this build no longer
    // has; treat it like a not-yet-loaded pack instead of crashing.
    val levels = if (isDaily) dailyPack?.levels else packs.getOrNull(packIndex)?.levels
    val levelStats = if (isDaily) dailyStats else packStats
    LaunchedEffect(isDaily) { if (isDaily) viewModel.refreshDaily() }
    LaunchedEffect(packIndex, levelIndex, levels) { viewModel.loadLevel(packIndex, levelIndex) }
    val levelData = levels?.getOrNull(levelIndex)
    if (levels == null || levelData == null) {
        AppScaffold(
            title = "",
            onNavigateBack = { backStack.pop() },
            isRefreshing = (isDaily && dailyPack == null) || (!isDaily && packs.isEmpty()),
            refreshEnabled = false,
        ) {}
        return
    }
    val activeLevelData =
        uiState.levelData.takeIf { uiState.packIndex == packIndex && uiState.levelIndex == levelIndex }
    val isReady = activeLevelData != null
    val resolvedLevelData = activeLevelData ?: levelData
    val currentLevelStats = levelStats[resolvedLevelData.id]
    GameBoardScreen(
        state =
            GameBoardUiState(
                levelData = resolvedLevelData,
                levelIndex = levelIndex,
                maxLevelIndex = levels.lastIndex,
                gameState = if (isReady) uiState.gameState else PipesGameState(),
                activeColor =
                    if (isReady &&
                        uiState.leftStart
                    ) {
                        uiState.activeColor
                    } else {
                        null
                    },
                activePath = if (isReady) uiState.activePath else emptyList(),
                isLevelWon = isReady && uiState.isLevelWon,
                isCompleted = currentLevelStats != null,
                colorblind = colorblind,
                moves = if (isReady) viewModel.getCurrentMoves() else 0,
                bestScore = currentLevelStats?.bestScore,
                canUndo = isReady && uiState.history.isNotEmpty(),
                showFillHint =
                    isReady &&
                        !uiState.isLevelWon &&
                        uiState.activeColor == null &&
                        BoardStatus.needsFill(resolvedLevelData, uiState.gameState),
            ),
        actions = viewModel,
        onBack = { backStack.pop() },
        onBackToPacks = {
            while (backStack.backStack.size > 1 && backStack.last() !is Route.PackSelector) {
                backStack.pop()
            }
        },
        onLevelChange = { newIndex ->
            val clamped = newIndex.coerceIn(0, levels.lastIndex)
            backStack.setLast(if (isDaily) Route.DailyGame(clamped) else Route.Game(packIndex, clamped))
        },
    )
}
