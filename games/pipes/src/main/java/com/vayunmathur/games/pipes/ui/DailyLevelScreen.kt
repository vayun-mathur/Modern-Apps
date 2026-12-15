package com.vayunmathur.games.pipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.pipes.R
import com.vayunmathur.games.pipes.Route
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.platform.PipesViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.WindowWidthClass
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.currentWindowWidthClass
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.LevelStats
import com.vayunmathur.library.util.NavBackStack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyLevelScreen(
    backStack: NavBackStack<Route>,
    viewModel: PipesViewModel,
) {
    val dailyPack by viewModel.dailyPack.collectAsState()
    val dailyStats by viewModel.dailyStats.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshDaily() }
    DailyLevelScreen(
        levels = dailyPack?.levels,
        dailyStats = dailyStats,
        onBack = { backStack.pop() },
        onOpenLevel = { index -> backStack.add(Route.DailyGame(index)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyLevelScreen(
    levels: List<LevelData>?,
    dailyStats: Map<String, LevelStats>,
    onBack: () -> Unit,
    onOpenLevel: (Int) -> Unit,
) {
    val widthClass = currentWindowWidthClass()
    val cellMinWidth =
        when (widthClass) {
            WindowWidthClass.Compact -> DAILY_CELL_MIN_DP.dp
            WindowWidthClass.Medium -> DAILY_CELL_MIN_MEDIUM_DP.dp
            WindowWidthClass.Expanded -> DAILY_CELL_MIN_EXPANDED_DP.dp
        }
    val gridSpacing =
        when (widthClass) {
            WindowWidthClass.Compact -> DAILY_GRID_SPACING_DP.dp
            WindowWidthClass.Medium -> DAILY_GRID_SPACING_MEDIUM_DP.dp
            WindowWidthClass.Expanded -> DAILY_GRID_SPACING_EXPANDED_DP.dp
        }
    AppScaffold(
        title = stringResource(R.string.daily_challenge),
        onNavigateBack = onBack,
        isRefreshing = levels == null,
        refreshEnabled = false,
    ) { paddingValues ->
        if (levels == null) return@AppScaffold
        val direction = LocalLayoutDirection.current
        val horizontalMargin = paneContentMargin()
        DesktopMaxWidthContainer(maxWidth = DesktopContentMaxWidth) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(cellMinWidth),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = paddingValues.calculateStartPadding(direction) + horizontalMargin,
                        end = paddingValues.calculateEndPadding(direction) + horizontalMargin,
                        top = paddingValues.calculateTopPadding() + DAILY_GRID_PADDING_DP.dp,
                        bottom = paddingValues.calculateBottomPadding() + DAILY_GRID_PADDING_DP.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
            ) {
                itemsIndexed(levels, key = { _, levelData -> levelData.id }) { index, levelData ->
                    val levelNumber = index + 1
                    val levelStat = dailyStats[levelData.id]
                    val levelDescription =
                        when {
                            levelStat == null -> stringResource(R.string.daily_level_card_unsolved, levelNumber)
                            levelStat.bestScore <= levelData.optimalMoves ->
                                stringResource(R.string.daily_level_card_optimal, levelNumber)
                            else -> stringResource(R.string.daily_level_card_completed, levelNumber)
                        }
                    Card(
                        onClick = { onOpenLevel(index) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = DAILY_CELL_MIN_HEIGHT_DP.dp)
                                    .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Spacer(Modifier.size(DAILY_BADGE_DP.dp))
                            Text(
                                text = "$levelNumber",
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .semantics { contentDescription = levelDescription },
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(Modifier.size(DAILY_BADGE_DP.dp).clearAndSetSemantics {}, Alignment.Center) {
                                when {
                                    levelStat == null -> return@Box
                                    levelStat.bestScore <= levelData.optimalMoves -> IconStar()
                                    else -> IconCheck()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val DAILY_CELL_MIN_DP = 88
private const val DAILY_CELL_MIN_MEDIUM_DP = 112
private const val DAILY_CELL_MIN_EXPANDED_DP = 120
private const val DAILY_GRID_PADDING_DP = 16
private const val DAILY_GRID_SPACING_DP = 12
private const val DAILY_GRID_SPACING_MEDIUM_DP = 14
private const val DAILY_GRID_SPACING_EXPANDED_DP = 16
private const val DAILY_CELL_MIN_HEIGHT_DP = 48
private const val DAILY_BADGE_DP = 20
