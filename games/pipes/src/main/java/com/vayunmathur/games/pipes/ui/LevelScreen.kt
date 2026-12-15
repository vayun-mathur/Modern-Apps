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
import com.vayunmathur.games.pipes.ui.components.LevelThumbnail
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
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
fun LevelScreen(
    backStack: NavBackStack<Route>,
    viewModel: PipesViewModel,
    packIndex: Int,
) {
    val packs by viewModel.packs.collectAsState()
    // See GameScreen: a stale restored pack index must not crash composition.
    val pack = packs.getOrNull(packIndex)
    val levelStats by viewModel.levelStats.collectAsState()
    LevelScreen(
        levels = pack?.levels,
        levelStats = levelStats,
        isLoading = pack == null && packs.isEmpty(),
        onBack = { backStack.pop() },
        onOpenLevel = { index -> backStack.add(Route.Game(packIndex, index)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LevelScreen(
    levels: List<LevelData>?,
    levelStats: Map<String, LevelStats>,
    isLoading: Boolean = false,
    onBack: () -> Unit,
    onOpenLevel: (Int) -> Unit,
) {
    val widthClass = currentWindowWidthClass()
    val cellMinWidth =
        when (widthClass) {
            WindowWidthClass.Compact -> GRID_CELL_MIN_DP.dp
            WindowWidthClass.Medium -> GRID_CELL_MIN_MEDIUM_DP.dp
            WindowWidthClass.Expanded -> GRID_CELL_MIN_EXPANDED_DP.dp
        }
    val gridSpacing =
        when (widthClass) {
            WindowWidthClass.Compact -> GRID_SPACING_DP.dp
            WindowWidthClass.Medium -> GRID_SPACING_MEDIUM_DP.dp
            WindowWidthClass.Expanded -> GRID_SPACING_EXPANDED_DP.dp
        }
    AppScaffold(
        title = stringResource(R.string.level_selector),
        onNavigateBack = onBack,
        isRefreshing = isLoading,
        refreshEnabled = false,
    ) { paddingValues ->
        if (levels == null) return@AppScaffold
        val direction = LocalLayoutDirection.current
        val horizontalMargin = paneContentMargin()
        DesktopMaxWidthContainer(maxWidth = LEVEL_GRID_MAX_WIDTH_DP.dp) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(cellMinWidth),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = paddingValues.calculateStartPadding(direction) + horizontalMargin,
                        end = paddingValues.calculateEndPadding(direction) + horizontalMargin,
                        top = paddingValues.calculateTopPadding() + GRID_PADDING_DP.dp,
                        bottom = paddingValues.calculateBottomPadding() + GRID_PADDING_DP.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
            ) {
                itemsIndexed(levels, key = { _, levelData -> levelData.id }) { index, levelData ->
                    LevelCell(
                        levelData = levelData,
                        index = index,
                        stat = levelStats[levelData.id],
                        onOpen = { onOpenLevel(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LevelCell(
    levelData: LevelData,
    index: Int,
    stat: LevelStats?,
    onOpen: () -> Unit,
) {
    val levelNumber = index + 1
    val levelDescription =
        when {
            stat == null -> stringResource(R.string.level_card_unsolved, levelNumber)
            stat.bestScore <= levelData.optimalMoves -> stringResource(R.string.level_card_optimal, levelNumber)
            else -> stringResource(R.string.level_card_completed, levelNumber)
        }
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CELL_MIN_HEIGHT_DP.dp)
                    .padding(CELL_PADDING_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CELL_ITEM_SPACING_DP.dp),
        ) {
            if (levelData.cells.size < levelData.rows * levelData.cols) {
                LevelThumbnail(levelData, Modifier.size(THUMBNAIL_DP.dp).clearAndSetSemantics {})
            } else {
                Spacer(Modifier.size(RESULT_BADGE_DP.dp))
            }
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
            Box(
                Modifier.size(RESULT_BADGE_DP.dp).clearAndSetSemantics {},
                Alignment.Center,
            ) {
                when {
                    stat == null -> return@Box
                    stat.bestScore <= levelData.optimalMoves -> IconStar()
                    else -> IconCheck()
                }
            }
        }
    }
}

private const val GRID_CELL_MIN_DP = 88
private const val GRID_CELL_MIN_MEDIUM_DP = 112
private const val GRID_CELL_MIN_EXPANDED_DP = 120
private const val GRID_PADDING_DP = 16
private const val GRID_SPACING_DP = 12
private const val GRID_SPACING_MEDIUM_DP = 14
private const val GRID_SPACING_EXPANDED_DP = 16
private const val LEVEL_GRID_MAX_WIDTH_DP = 960
private const val CELL_MIN_HEIGHT_DP = 48
private const val CELL_PADDING_DP = 8
private const val CELL_ITEM_SPACING_DP = 4
private const val THUMBNAIL_DP = 24
private const val RESULT_BADGE_DP = 20
