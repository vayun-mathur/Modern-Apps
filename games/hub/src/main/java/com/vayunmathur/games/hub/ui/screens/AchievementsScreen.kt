package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.dao.AchievementWithProgress
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.domain.KnownGames
import com.vayunmathur.games.hub.ui.components.AchievementRow
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth

private val ACHIEVEMENTS_GRID_MIN_CELL = 340.dp

/** Kinds of achievement filter. */
enum class AchievementFilter { ALL, LOCKED, UNLOCKED }

@Composable
fun AchievementsScreen(
    viewModel: GameHubViewModel,
    modifier: Modifier = Modifier,
    initialGameFilter: String? = null,
) {
    val allAchievements by viewModel.allAchievementsFlow.collectAsStateWithLifecycle()
    val games by viewModel.gamesFlow.collectAsStateWithLifecycle()
    AchievementsScreen(
        allAchievements = allAchievements,
        games = games,
        modifier = modifier,
        initialGameFilter = initialGameFilter,
    )
}

@Composable
fun AchievementsScreen(
    allAchievements: List<AchievementWithProgress>,
    games: List<HubGameEntity>,
    modifier: Modifier = Modifier,
    initialGameFilter: String? = null,
) {
    // Saveable so search and filters survive the tab pager disposing this page on a swipe
    // (see GamesListScreen), plus rotation and process death.
    var search by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf(AchievementFilter.ALL) }
    var gameFilter by rememberSaveable { mutableStateOf(initialGameFilter) }
    val expanded = isExpandedWidth()

    val gameNames = remember(games) { games.associate { it.gameId to it.displayName } }
    fun nameOf(gameId: String) = KnownGames.displayName(gameId, gameNames[gameId])

    val gameIds = remember(games, allAchievements) {
        (games.map { it.gameId } + allAchievements.map { it.gameId }).distinct()
            .sortedBy { KnownGames.displayName(it, gameNames[it]).lowercase() }
    }

    val query = search.trim()
    val filtered = remember(allAchievements, query, statusFilter, gameFilter, gameNames) {
        var list = allAchievements
        if (query.isNotEmpty()) {
            list = list.filter {
                it.name.contains(query, true) || it.description.contains(query, true) ||
                    nameOf(it.gameId).contains(query, true)
            }
        }
        list = when (statusFilter) {
            AchievementFilter.LOCKED -> list.filter { !it.isUnlocked }
            AchievementFilter.UNLOCKED -> list.filter { it.isUnlocked }
            AchievementFilter.ALL -> list
        }
        if (gameFilter != null) list = list.filter { it.gameId == gameFilter }
        list.sortedWith(
            compareBy<AchievementWithProgress> { !it.isUnlocked }
                .thenBy { it.gameId }
                .thenBy { it.name },
        )
    }

    AppScaffold(
        title = "",
        search = ScaffoldSearch(
            query = search,
            onQueryChange = { search = it },
            placeholder = stringResource(R.string.search),
        ),
    ) { padding ->
        if (expanded) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(ACHIEVEMENTS_GRID_MIN_CELL),
                modifier = modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    StatusFilterRow(
                        statusFilter = statusFilter,
                        onSelect = { statusFilter = it },
                        horizontalPadding = 0.dp,
                    )
                }
                if (gameIds.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        GameFilterRow(
                            gameIds = gameIds,
                            gameFilter = gameFilter,
                            nameOf = ::nameOf,
                            onSelect = { gameFilter = it },
                            horizontalPadding = 0.dp,
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        NoMatchingAchievementsText(horizontalPadding = 0.dp)
                    }
                }
                gridItems(filtered, key = { "${it.gameId}:${it.achievementId}" }) { ach ->
                    AchievementRow(
                        item = ach,
                        showGameTag = true,
                        gameNames = gameNames,
                        cardPadding = PaddingValues(0.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    StatusFilterRow(
                        statusFilter = statusFilter,
                        onSelect = { statusFilter = it },
                        horizontalPadding = 16.dp,
                    )
                }
                if (gameIds.isNotEmpty()) {
                    item {
                        GameFilterRow(
                            gameIds = gameIds,
                            gameFilter = gameFilter,
                            nameOf = ::nameOf,
                            onSelect = { gameFilter = it },
                            horizontalPadding = 16.dp,
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item { NoMatchingAchievementsText(horizontalPadding = 16.dp) }
                }
                items(filtered, key = { "${it.gameId}:${it.achievementId}" }) { ach ->
                    AchievementRow(item = ach, showGameTag = true, gameNames = gameNames)
                }
            }
        }
    }
}

@Composable
private fun StatusFilterRow(
    statusFilter: AchievementFilter,
    onSelect: (AchievementFilter) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = statusFilter == AchievementFilter.ALL,
                onClick = { onSelect(AchievementFilter.ALL) },
                label = { Text(stringResource(R.string.all)) },
            )
        }
        item {
            FilterChip(
                selected = statusFilter == AchievementFilter.UNLOCKED,
                onClick = { onSelect(AchievementFilter.UNLOCKED) },
                label = { Text(stringResource(R.string.filter_unlocked)) },
            )
        }
        item {
            FilterChip(
                selected = statusFilter == AchievementFilter.LOCKED,
                onClick = { onSelect(AchievementFilter.LOCKED) },
                label = { Text(stringResource(R.string.filter_locked)) },
            )
        }
    }
}

@Composable
private fun GameFilterRow(
    gameIds: List<String>,
    gameFilter: String?,
    nameOf: (String) -> String,
    onSelect: (String?) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = gameFilter == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.all_games)) },
            )
        }
        items(gameIds, key = { it }) { gid ->
            FilterChip(
                selected = gameFilter == gid,
                onClick = { onSelect(if (gameFilter == gid) null else gid) },
                label = { Text(nameOf(gid), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun NoMatchingAchievementsText(horizontalPadding: androidx.compose.ui.unit.Dp) {
    Text(
        stringResource(R.string.no_matching_achievements),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(horizontal = horizontalPadding, vertical = 16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}
