package com.vayunmathur.games.wordmaker.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.wordmaker.data.Difficulty
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.game.GameModeChooser

@Composable
fun DifficultyDropdown(selected: Difficulty, onSelected: (Difficulty) -> Unit) {
    GameModeChooser(
        selected = selected,
        options = Difficulty.entries,
        label = { stringResource(difficultyLabel(it)) },
        onSelect = onSelected,
        // Sits inline in the lobby rather than in an app bar, so it takes body type.
        textStyle = MaterialTheme.typography.bodyLarge,
    )
}

private fun difficultyLabel(difficulty: Difficulty) = when (difficulty) {
    Difficulty.EASY -> UiR.string.easy
    Difficulty.MEDIUM -> UiR.string.medium
    Difficulty.HARD -> UiR.string.hard
}
