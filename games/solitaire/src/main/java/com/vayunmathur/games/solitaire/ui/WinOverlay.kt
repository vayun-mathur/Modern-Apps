package com.vayunmathur.games.solitaire.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.GameResultOverlay
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.R as UiR

/** Solitaire's win card, delegating to the shared [GameResultOverlay]. */
@Composable
fun WinOverlay(
    elapsedSeconds: Int,
    moveCount: Int,
    onNewGame: () -> Unit,
    onBack: () -> Unit,
) {
    GameResultOverlay(
        title = stringResource(R.string.congratulations),
        won = true,
        onPlayAgain = onNewGame,
        onBack = onBack,
        playAgainLabel = stringResource(UiR.string.new_game),
        backLabel = stringResource(UiR.string.back),
    ) {
        Text(
            "${stringResource(UiR.string.time)}: ${formatDuration(elapsedSeconds)}",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${stringResource(R.string.moves)}: $moveCount",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
