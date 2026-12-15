package com.vayunmathur.games.sudoku.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.sudoku.R
import com.vayunmathur.games.sudoku.Route
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.GameStats
import com.vayunmathur.games.sudoku.data.SudokuGameState
import com.vayunmathur.games.sudoku.platform.SudokuViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack

private val HomeExpandedMaxWidth = 960.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    backStack: NavBackStack<Route>,
    viewModel: SudokuViewModel,
) {
    val uiState by viewModel.uiState.collectAsState()
    val answerMode by viewModel.answerMode.collectAsState()
    val highlightMistakes by viewModel.highlightMistakes.collectAsState()
    val sizeStats by viewModel.sizeStats.collectAsState()
    val active = uiState.game?.takeIf { !it.isWon && !it.isGameOver }

    HomeScreen(
        active = active,
        answerMode = answerMode,
        highlightMistakes = highlightMistakes,
        sizeStats = sizeStats,
        onAnswerModeChange = viewModel::setAnswerMode,
        onHighlightMistakesChange = viewModel::setHighlightMistakes,
        onContinue = { game ->
            backStack.add(
                Route.Game(GameConfig(game.size, game.difficulty, game.answerMode)),
            )
        },
        onNewGame = { config ->
            viewModel.newGame(config)
            backStack.add(Route.Game(config))
        },
        onOpenGameCenter = { backStack.add(Route.GameCenter) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    active: SudokuGameState?,
    answerMode: Boolean,
    highlightMistakes: Boolean,
    sizeStats: Map<BoardSize, GameStats>,
    onAnswerModeChange: (Boolean) -> Unit,
    onHighlightMistakesChange: (Boolean) -> Unit,
    onContinue: (SudokuGameState) -> Unit,
    onNewGame: (GameConfig) -> Unit,
    onOpenGameCenter: () -> Unit,
) {
    var size by rememberSaveable { mutableStateOf(GameConfig().size) }
    var difficulty by rememberSaveable { mutableStateOf(GameConfig().difficulty) }
    val expanded = isExpandedWidth()

    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            GameTopBarActions(onOpenGameCenter = onOpenGameCenter)
        },
    ) { padding ->
        if (expanded) {
            // Wide tablets/desktops: place game setup beside the statistics column so all three
            // board-size records remain visible without scrolling.
            DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = HomeExpandedMaxWidth) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(Spacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        Modifier
                            .weight(1.25f)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        HomeControls(
                            active = active,
                            size = size,
                            onSizeChange = { size = it },
                            difficulty = difficulty,
                            onDifficultyChange = { difficulty = it },
                            answerMode = answerMode,
                            onAnswerModeChange = onAnswerModeChange,
                            highlightMistakes = highlightMistakes,
                            onHighlightMistakesChange = onHighlightMistakesChange,
                            onContinue = onContinue,
                            onNewGame = { onNewGame(GameConfig(size, difficulty, answerMode)) },
                        )
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        Text(
                            stringResource(R.string.statistics),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                        BoardSize.entries.forEach { boardSize ->
                            SizeStatsCard(
                                size = boardSize,
                                stats = sizeStats[boardSize] ?: GameStats(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        } else {
            // Compact/medium windows: single column letterboxed on medium screens.
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    HomeControls(
                        active = active,
                        size = size,
                        onSizeChange = { size = it },
                        difficulty = difficulty,
                        onDifficultyChange = { difficulty = it },
                        answerMode = answerMode,
                        onAnswerModeChange = onAnswerModeChange,
                        highlightMistakes = highlightMistakes,
                        onHighlightMistakesChange = onHighlightMistakesChange,
                        onContinue = onContinue,
                        onNewGame = { onNewGame(GameConfig(size, difficulty, answerMode)) },
                    )
                    Text(
                        stringResource(R.string.statistics),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        BoardSize.entries.forEach { boardSize ->
                            SizeStatsCard(
                                size = boardSize,
                                stats = sizeStats[boardSize] ?: GameStats(),
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeControls(
    active: SudokuGameState?,
    size: BoardSize,
    onSizeChange: (BoardSize) -> Unit,
    difficulty: Difficulty,
    onDifficultyChange: (Difficulty) -> Unit,
    answerMode: Boolean,
    onAnswerModeChange: (Boolean) -> Unit,
    highlightMistakes: Boolean,
    onHighlightMistakesChange: (Boolean) -> Unit,
    onContinue: (SudokuGameState) -> Unit,
    onNewGame: () -> Unit,
) {
    ExpandVisibility(visible = active != null) {
        if (active != null) {
            Button(
                onClick = { onContinue(active) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.continue_label)) }
        }
    }
    Text(
        stringResource(R.string.board_size),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.semantics { heading() },
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        BoardSize.entries.forEachIndexed { index, value ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index, BoardSize.entries.size),
                onClick = { onSizeChange(value) },
                selected = size == value,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    value.displayName(),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Text(
        stringResource(R.string.difficulty),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.semantics { heading() },
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Difficulty.entries.forEachIndexed { index, value ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index, Difficulty.entries.size),
                onClick = { onDifficultyChange(value) },
                selected = difficulty == value,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    value.displayName(),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    SettingsSwitchRow(
        title = stringResource(R.string.answer_mode),
        supportingText = stringResource(R.string.answer_mode_description),
        checked = answerMode,
        onCheckedChange = onAnswerModeChange,
        modifier = Modifier.fillMaxWidth(),
    )
    SettingsSwitchRow(
        title = stringResource(R.string.highlight_mistakes),
        supportingText = stringResource(R.string.highlight_mistakes_description),
        checked = highlightMistakes,
        onCheckedChange = onHighlightMistakesChange,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = onNewGame,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.new_game)) }
}

@Composable
private fun SizeStatsCard(
    size: BoardSize,
    stats: GameStats,
    modifier: Modifier = Modifier,
) {
    Card(modifier.semantics(mergeDescendants = true) {}) {
        Column(
            Modifier
                .padding(Spacing.md)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                size.displayName(),
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${stats.gamesWon}/${stats.gamesPlayed}",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.won),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (stats.bestTimeSeconds < Int.MAX_VALUE) {
                Text(
                    formatDuration(stats.bestTimeSeconds),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
