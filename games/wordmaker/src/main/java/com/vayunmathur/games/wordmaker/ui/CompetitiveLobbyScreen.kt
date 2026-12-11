package com.vayunmathur.games.wordmaker.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyActions
import com.vayunmathur.games.wordmaker.platform.CompetitiveLobbyUiState
import com.vayunmathur.games.wordmaker.ui.components.DifficultyDropdown
import com.vayunmathur.games.wordmaker.ui.components.WordMakerModeChooser
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.GameTopBarActions
import kotlin.math.abs
import com.vayunmathur.library.ui.R as UiR

@Composable
fun CompetitiveLobbyScreen(
    state: CompetitiveLobbyUiState,
    actions: CompetitiveLobbyActions,
    onOpenGameCenter: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val difficulty = state.difficulty
    val result = state.result

    AppScaffold(
        title = {
            WordMakerModeChooser(
                selected = state.gameMode,
                onSelected = { actions.setGameMode(it) },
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
        DesktopMaxWidthContainer(modifier = Modifier.padding(innerPadding)) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.competitive_score, state.score),
                        modifier = Modifier.semantics { heading() },
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        textAlign = TextAlign.Center,
                    )

                    result?.let {
                        Spacer(Modifier.height(24.dp))
                        Text(
                            text =
                                if (it.won) {
                                    pluralStringResource(R.plurals.competitive_solved, abs(it.delta), it.delta)
                                } else {
                                    pluralStringResource(R.plurals.competitive_timed_out, abs(it.delta), it.delta)
                                },
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (it.won) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                            textAlign = TextAlign.Center,
                        )
                    }

                    Spacer(Modifier.height(32.dp))
                    Text(
                        stringResource(R.string.competitive_difficulty),
                        modifier = Modifier.semantics { heading() },
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    DifficultyDropdown(selected = difficulty, onSelected = { actions.setDifficulty(it) })
                    Text(
                        pluralStringResource(
                            R.plurals.competitive_time_limit,
                            difficulty.timeLimitSeconds,
                            difficulty.timeLimitSeconds,
                        ),
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(32.dp))
                    Button(onClick = { actions.loadNextCompetitiveLevel() }) {
                        Text(
                            stringResource(
                                if (result == null) R.string.competitive_start else UiR.string.next_level,
                            ),
                        )
                    }
                }
            }
        }
    }
}
