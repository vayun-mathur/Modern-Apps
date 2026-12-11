package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.TmdbImageUrl
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.DetailUiState

@Composable
internal fun ExpandedDetailBody(
    detail: MediaDetail,
    state: DetailUiState,
    onSeasonChange: (Int) -> Unit,
    onToggleWatchlist: () -> Unit,
    onOpenListPicker: () -> Unit,
    onPlay: (season: Int, episode: Int) -> Unit,
    onResolve: (season: Int, episode: Int) -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onOpenAddons: () -> Unit,
    notesSection: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                modifier = Modifier.weight(0.36f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsyncImage(
                    model = TmdbImageUrl.poster(detail.posterPath),
                    contentDescription = detail.title,
                    modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                    contentScale = ContentScale.Crop,
                )
                detail.year?.let { Text("Year: $it") }
                detail.runtimeMinutes?.let { Text("Runtime: $it min") }
                DetailActionButtons(
                    detail = detail,
                    state = state,
                    onToggleWatchlist = onToggleWatchlist,
                    onOpenListPicker = onOpenListPicker,
                    onPlay = onPlay,
                    onResolve = onResolve,
                    includeMoviePlay = true,
                )
                DetailStatusBanners(state = state, onOpenAddons = onOpenAddons)
            }
            Column(
                modifier = Modifier.weight(0.64f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (detail.backdropPath != null) {
                    AsyncImage(
                        model = TmdbImageUrl.backdrop(detail.backdropPath),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        contentScale = ContentScale.Crop,
                    )
                }
                if (detail.overview.isNotBlank()) {
                    Text(detail.overview, style = MaterialTheme.typography.bodyMedium)
                }
                if (detail.mediaType == MediaType.TV) {
                    Text(
                        stringResource(R.string.episodes),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    SeasonDropdown(
                        seasons = detail.seasons,
                        selectedSeason = state.selectedSeason,
                        onSelect = onSeasonChange,
                    )
                    state.episodes.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            pair.forEach { episode ->
                                Box(Modifier.weight(1f)) {
                                    EpisodeCard(
                                        episode = episode,
                                        onPlay = {
                                            onResolve(episode.seasonNumber, episode.episodeNumber)
                                            onPlay(episode.seasonNumber, episode.episodeNumber)
                                        },
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                MediaRow(stringResource(R.string.more_like_this), detail.recommendations, onOpenDetail)
                notesSection()
            }
        }
    }
}

@Composable
internal fun DetailActionButtons(
    detail: MediaDetail,
    state: DetailUiState,
    onToggleWatchlist: () -> Unit,
    onOpenListPicker: () -> Unit,
    onPlay: (season: Int, episode: Int) -> Unit,
    onResolve: (season: Int, episode: Int) -> Unit,
    includeMoviePlay: Boolean,
) {
    if (includeMoviePlay && detail.mediaType == MediaType.MOVIE) {
        Button(
            onClick = {
                onResolve(0, 0)
                onPlay(0, 0)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (state.resolving) "Resolving\u2026" else "Play") }
    }
    OutlinedButton(onClick = onToggleWatchlist, modifier = Modifier.fillMaxWidth()) {
        Text(if (state.watchlisted) "Remove from watchlist" else "Add to watchlist")
    }
    OutlinedButton(
        onClick = onOpenListPicker,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.add_to_list))
    }
}

@Composable
internal fun DetailStatusBanners(
    state: DetailUiState,
    onOpenAddons: () -> Unit,
) {
    if (state.providerMissing) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.no_addons_yet),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = onOpenAddons) {
                    Text(stringResource(R.string.open_addon_manager))
                }
            }
        }
    }
    state.resolveError?.let { error ->
        Text(
            "Resolve failed: $error",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    state.source?.let { source ->
        Text("Resolved: ${source.title}", style = MaterialTheme.typography.bodySmall)
    }
}
