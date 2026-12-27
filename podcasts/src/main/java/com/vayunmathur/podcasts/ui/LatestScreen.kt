package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconInbox
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.domain.LatestFilter
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.ui.components.EpisodeRow
import java.util.Locale

/** Unified Latest episodes inbox with search, filter chips, pull-to-refresh, and offline banner. */
@Composable
fun LatestScreen(
    state: PodcastsUiState,
    onAction: (PodcastAction) -> Unit,
    onOpenEpisode: (String) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val filtered = filterLatestEpisodes(state)
    AppScaffold(
        title = stringResource(R.string.tab_latest),
        search =
            ScaffoldSearch(
                query = state.searchQuery,
                onQueryChange = { onAction(PodcastAction.Search(it)) },
                placeholder = stringResource(R.string.search),
            ),
        isRefreshing = state.isRefreshing,
        onRefresh = { onAction(PodcastAction.Refresh) },
        actions = {
            IconButton(onClick = onOpenDownloads) { IconDownload() }
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            LatestFilterRow(
                selected = state.latestFilter,
                onSelect = { onAction(PodcastAction.SelectLatestFilter(it)) },
            )
            if (state.catalogSyncFailed) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.catalog_offline_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (filtered.isEmpty()) {
                val isSearch = state.searchQuery.isNotBlank()
                EmptyState(
                    title = stringResource(if (isSearch) R.string.latest_search_empty else R.string.latest_empty_title),
                    message = if (isSearch) null else stringResource(R.string.latest_empty_message),
                    icon = { IconInbox() },
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.id }) { ep ->
                        val showTitle = state.showsById[ep.showId]?.title.orEmpty()
                        EpisodeRow(
                            episode = ep,
                            showTitle = showTitle,
                            onOpen = { onOpenEpisode(ep.id) },
                            onAction = onAction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LatestFilterRow(
    selected: LatestFilter,
    onSelect: (LatestFilter) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(LatestFilter.entries) { filter ->
            val labelRes =
                when (filter) {
                    LatestFilter.ALL -> R.string.filter_all
                    LatestFilter.UNPLAYED -> R.string.filter_unplayed
                    LatestFilter.DOWNLOADED -> R.string.filter_downloaded
                }
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }
}

private fun filterLatestEpisodes(state: PodcastsUiState): List<PodcastEpisode> {
    val q = state.searchQuery.trim().lowercase(Locale.US)
    return state.subscribedEpisodes.filter { ep ->
        val matchesChip =
            when (state.latestFilter) {
                LatestFilter.ALL -> true
                LatestFilter.UNPLAYED -> !ep.played
                LatestFilter.DOWNLOADED -> ep.downloadStatus == DownloadStatus.DOWNLOADED
            }
        val showTitle = state.showsById[ep.showId]?.title.orEmpty()
        val matchesQuery =
            q.isEmpty() ||
                ep.title.lowercase(Locale.US).contains(q) ||
                showTitle.lowercase(Locale.US).contains(q)
        matchesChip && matchesQuery
    }
}
