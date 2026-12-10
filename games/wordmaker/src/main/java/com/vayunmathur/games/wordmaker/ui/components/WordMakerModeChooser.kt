package com.vayunmathur.games.wordmaker.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.library.ui.game.GameModeChooser

/**
 * The mode chooser wordmaker's screens put in their title slot.
 *
 * Wraps the shared [GameModeChooser] with wordmaker's own labels so its three screens cannot drift
 * apart again. [levelNumber] folds the level into the label for the ladder mode, which is why the bar
 * needs no separate title.
 */
@Composable
fun WordMakerModeChooser(
    selected: GameMode,
    onSelected: (GameMode) -> Unit,
    levelNumber: Int? = null,
) {
    GameModeChooser(
        selected = selected,
        options = GameMode.entries,
        label = { mode ->
            if (mode == GameMode.CASUAL && levelNumber != null) {
                stringResource(R.string.level_number, levelNumber)
            } else {
                stringResource(gameModeLabel(mode))
            }
        },
        menuLabel = { stringResource(gameModeLabel(it)) },
        onSelect = onSelected,
    )
}

private fun gameModeLabel(mode: GameMode) = when (mode) {
    GameMode.CASUAL -> R.string.mode_casual
    GameMode.COMPETITIVE -> R.string.mode_competitive
    GameMode.DAILY -> R.string.mode_daily
}
