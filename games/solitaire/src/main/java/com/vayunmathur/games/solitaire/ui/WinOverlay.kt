package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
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
}
