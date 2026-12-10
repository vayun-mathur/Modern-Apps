package com.vayunmathur.games.wordmaker.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyUiState
import com.vayunmathur.games.wordmaker.platform.WordMakerViewModel

@Composable
fun CompetitiveLobbyPage(
    viewModel: WordMakerViewModel,
    onOpenGameCenter: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val gameMode by viewModel.gameMode.collectAsState()
    val difficulty by viewModel.difficulty.collectAsState()
    val score by viewModel.competitiveScore.collectAsState()
    val result by viewModel.competitiveResult.collectAsState()

    CompetitiveLobbyScreen(
        state = CompetitiveLobbyUiState(
            gameMode = gameMode,
            difficulty = difficulty,
            score = score,
            result = result,
        ),
        actions = viewModel,
        onOpenGameCenter = onOpenGameCenter,
        onOpenSettings = onOpenSettings,
    )
}
