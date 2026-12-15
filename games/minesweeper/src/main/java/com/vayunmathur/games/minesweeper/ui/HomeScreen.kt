package com.vayunmathur.games.minesweeper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.minesweeper.R
import com.vayunmathur.games.minesweeper.Route
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.GameStats
import com.vayunmathur.games.minesweeper.platform.MinesweeperViewModel
import com.vayunmathur.games.minesweeper.ui.dialogs.GameConfigDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack

private val HomeWideMaxWidth = 960.dp
private val MinTouchTarget = 48.dp
private const val SIDE_STATS_WEIGHT = 1.5f

@Composable
fun HomeScreen(
    backStack: NavBackStack<Route>,
    viewModel: MinesweeperViewModel,
) {
    val uiState by viewModel.uiState.collectAsState()
    val sizeStats by viewModel.sizeStats.collectAsState()
    val hasActiveGame = uiState.game?.isOver == false
    var showConfig by rememberSaveable { mutableStateOf(false) }

    HomeScreen(
        hasActiveGame = hasActiveGame,
        sizeStats = sizeStats,
        onContinue = { backStack.add(Route.Game(uiState.config)) },
        onNewGame = { showConfig = true },
        onOpenGameCenter = { backStack.add(Route.GameCenter) },
    )

    if (showConfig) {
        GameConfigDialog(
            // Seeded with the last thing played, so a player grinding one setting taps twice.
            initial = uiState.config,
            onStart = { config ->
                showConfig = false
                viewModel.newGame(config)
                backStack.add(Route.Game(config))
            },
            onDismiss = { showConfig = false },
        )
    }
}

@Composable
fun HomeScreen(
    hasActiveGame: Boolean,
    sizeStats: Map<BoardSize, GameStats>,
    onContinue: () -> Unit,
    onNewGame: () -> Unit,
    onOpenGameCenter: () -> Unit,
) {
    val sideBySide = isExpandedWidth() || isCompactHeight()

    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            GameTopBarActions(onOpenGameCenter = onOpenGameCenter)
        },
    ) { padding ->
        if (sideBySide) {
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = HomeWideMaxWidth,
            ) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HomeActionsColumn(
                        hasActiveGame = hasActiveGame,
                        onContinue = onContinue,
                        onNewGame = onNewGame,
                        modifier = Modifier.weight(1f),
                    )
                    HomeStatsSection(
                        sizeStats = sizeStats,
                        modifier = Modifier.weight(SIDE_STATS_WEIGHT),
                    )
                }
            }
        } else {
            // Menu column; letterboxed on medium/wide portrait windows so buttons and stat
            // cards keep a readable measure.
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    HomeActionsColumn(
                        hasActiveGame = hasActiveGame,
                        onContinue = onContinue,
                        onNewGame = onNewGame,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HomeStatsSection(
                        sizeStats = sizeStats,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeActionsColumn(
    hasActiveGame: Boolean,
    onContinue: () -> Unit,
    onNewGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        ExpandVisibility(visible = hasActiveGame) {
            Button(
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
            ) {
                Text(
                    stringResource(R.string.continue_label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Button(
            onClick = onNewGame,
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
        ) {
            Text(
                stringResource(R.string.new_game),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeStatsSection(
    sizeStats: Map<BoardSize, GameStats>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.stats_heading),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            BoardSize.entries.forEach { size ->
                SizeStatsCard(
                    size = size,
                    stats = sizeStats[size] ?: GameStats(),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun SizeStatsCard(
    size: BoardSize,
    stats: GameStats,
    modifier: Modifier = Modifier,
) {
    val sizeName = size.displayName()
    val summaryDescription =
        if (stats.bestTimeSeconds < Int.MAX_VALUE) {
            stringResource(
                R.string.cd_size_stats_with_best,
                sizeName,
                stats.gamesWon,
                stats.gamesPlayed,
                formatDuration(stats.bestTimeSeconds),
            )
        } else {
            stringResource(
                R.string.cd_size_stats,
                sizeName,
                stats.gamesWon,
                stats.gamesPlayed,
            )
        }
    Card(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = summaryDescription
        },
    ) {
        Column(
            Modifier
                .padding(Spacing.md)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                sizeName,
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
                stringResource(R.string.cleared_count),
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
