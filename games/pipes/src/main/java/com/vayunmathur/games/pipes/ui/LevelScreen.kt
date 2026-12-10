package com.vayunmathur.games.pipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.pipes.R
import com.vayunmathur.games.pipes.Route
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.data.LevelPack
import com.vayunmathur.games.pipes.platform.PipesViewModel
import com.vayunmathur.games.pipes.ui.components.LevelThumbnail
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.LevelStats
import com.vayunmathur.library.util.NavBackStack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LevelScreen(
    backStack: NavBackStack<Route>,
    viewModel: PipesViewModel,
    packIndex: Int,
) {
    // See GameScreen: a stale restored pack index must not crash composition.
    val pack = LevelPack.packs.getOrNull(packIndex)
    val levelStats by viewModel.levelStats.collectAsState()
    AppScaffold(
        title = stringResource(R.string.level_selector),
        backStack = backStack,
        isRefreshing = pack == null && LevelPack.packs.isEmpty(),
    ) { paddingValues ->
        if (pack == null) return@AppScaffold
        LazyVerticalGrid(
            GridCells.Adaptive(GRID_CELL_MIN_DP.dp),
            Modifier.fillMaxSize(),
            contentPadding = paddingValues + PaddingValues(GRID_PADDING_DP.dp),
            verticalArrangement = Arrangement.spacedBy(GRID_SPACING_DP.dp),
            horizontalArrangement = Arrangement.spacedBy(GRID_SPACING_DP.dp),
        ) {
            itemsIndexed(pack.levels, key = { _, levelData -> levelData.id }) { index, levelData ->
                LevelCell(
                    levelData = levelData,
                    index = index,
                    stat = levelStats[levelData.id],
                    onOpen = { backStack.add(Route.Game(packIndex, index)) },
                )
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
                LevelThumbnail(levelData, Modifier.size(THUMBNAIL_DP.dp))
            } else {
                Spacer(Modifier.size(RESULT_BADGE_DP.dp))
            }
            Text(
                text = "${index + 1}",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.size(RESULT_BADGE_DP.dp),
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
private const val GRID_PADDING_DP = 16
private const val GRID_SPACING_DP = 12
private const val CELL_MIN_HEIGHT_DP = 48
private const val CELL_PADDING_DP = 8
private const val CELL_ITEM_SPACING_DP = 4
private const val THUMBNAIL_DP = 24
private const val RESULT_BADGE_DP = 20
