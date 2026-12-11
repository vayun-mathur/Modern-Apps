package com.vayunmathur.games.pipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.pipes.R
import com.vayunmathur.games.pipes.platform.DailyProgress
import com.vayunmathur.games.pipes.platform.PackProgress
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.game.DailyChallengeCard
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.ui.paneContentMargin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PackListScreen(
    packs: List<PackProgress>,
    onOpenPack: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenGameCenter: () -> Unit,
    daily: DailyProgress? = null,
    onOpenDaily: () -> Unit = {},
    isLoading: Boolean = false,
) {
    val title = stringResource(R.string.pack_selector)
    val topBarActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        GameTopBarActions(onOpenGameCenter = onOpenGameCenter, onOpenSettings = onOpenSettings)
    }

    if (!isMediumWidth()) {
        DetailLazyColumn(
            title = title,
            actions = topBarActions,
            isRefreshing = isLoading,
            refreshEnabled = false,
        ) {
            daily?.let {
                item(key = "daily_challenge") {
                    DailyChallengeCard(
                        day = it.day,
                        completed = it.completed,
                        total = it.total,
                        streak = it.streak,
                        onOpen = onOpenDaily,
                    )
                }
            }
            itemsIndexed(packs, key = { index, pack -> "${pack.name}_$index" }) { index, pack ->
                PackCard(pack = pack, onClick = { onOpenPack(index) })
            }
        }
        return
    }

    AppScaffold(
        title = title,
        actions = topBarActions,
        isRefreshing = isLoading,
        refreshEnabled = false,
    ) { pad ->
        val direction = LocalLayoutDirection.current
        val margin = paneContentMargin()
        DesktopMaxWidthContainer(maxWidth = PACK_GRID_MAX_WIDTH_DP.dp) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(PACK_CARD_MIN_WIDTH_DP.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = pad.calculateStartPadding(direction) + margin,
                        end = pad.calculateEndPadding(direction) + margin,
                        top = pad.calculateTopPadding() + Spacing.sm,
                        bottom = pad.calculateBottomPadding() + Spacing.lg,
                    ),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                daily?.let {
                    item(key = "daily_challenge", span = { GridItemSpan(maxLineSpan) }) {
                        DailyChallengeCard(
                            day = it.day,
                            completed = it.completed,
                            total = it.total,
                            streak = it.streak,
                            onOpen = onOpenDaily,
                        )
                    }
                }
                itemsIndexed(packs, key = { index, pack -> "${pack.name}_$index" }) { index, pack ->
                    PackCard(pack = pack, onClick = { onOpenPack(index) })
                }
            }
        }
    }
}

@Composable
private fun PackCard(
    pack: PackProgress,
    onClick: () -> Unit,
) {
    val shapeLabel = pack.shape.replaceFirstChar { it.uppercase() }
    val showShapeSubtitle =
        shapeLabel.isNotBlank() && !shapeLabel.equals(pack.name, ignoreCase = true)
    val progressSpoken = stringResource(R.string.pack_progress_description, pack.completed, pack.total)
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = PACK_CARD_MIN_HEIGHT_DP.dp)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = pack.name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showShapeSubtitle) {
                    Text(
                        text = shapeLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = "${pack.completed}/${pack.total}",
                modifier = Modifier.semantics { contentDescription = progressSpoken },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private const val PACK_CARD_MIN_HEIGHT_DP = 48
private const val PACK_CARD_MIN_WIDTH_DP = 280
private const val PACK_GRID_MAX_WIDTH_DP = 1080
