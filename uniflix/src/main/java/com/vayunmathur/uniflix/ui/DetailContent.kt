package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.TmdbImageUrl
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.ui.dialogs.AddToListPickerDialog
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.DetailUiState

// DIALOG LOCAL EXCEPTION: the add-to-list picker files this screen's current
// detail title into the live user-lists flow supplied by the host; both are
// in-memory screen state that cannot be serialised into a Route's arguments,
// so the picker stays local to the detail screen.
/**
 * Stateless detail body: hero art, overview, seasons/episodes, watchlist,
 * resolve and recommendations. The notes section is a slot because it reads
 * the local repository; [DetailScreen] supplies it and captures pass none.
 */
@Composable
fun DetailContent(
    state: DetailUiState,
    onBack: () -> Unit,
    onSeasonChange: (Int) -> Unit = {},
    onToggleWatchlist: () -> Unit = {},
    onPlay: (season: Int, episode: Int) -> Unit = { _, _ -> },
    onResolve: (season: Int, episode: Int) -> Unit = { _, _ -> },
    onOpenDetail: (MediaItem) -> Unit = {},
    onOpenAddons: () -> Unit = {},
    onRetry: () -> Unit = {},
    userLists: List<UserList> = emptyList(),
    onAddToList: (UserList) -> Unit = {},
    onCreateListAndAdd: (String) -> Unit = {},
    notesSection: @Composable () -> Unit = {},
) {
    var showListPicker by remember { mutableStateOf(false) }
    val detail = state.detail
    AppScaffold(
        title = detail?.title ?: "Detail",
        onNavigateBack = onBack,
        isRefreshing = state.loading,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            if (state.loading && detail == null) {
                return@DesktopMaxWidthContainer
            }
            if (detail == null) {
                ErrorState(
                    title = "Detail failed to load",
                    retryLabel = "Retry",
                    onRetry = onRetry,
                )
                return@DesktopMaxWidthContainer
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsyncImage(
                    model = TmdbImageUrl.backdrop(detail.backdropPath),
                    contentDescription = detail.title,
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.FillWidth,
                )
                if (detail.mediaType == MediaType.MOVIE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AsyncImage(
                            model = TmdbImageUrl.poster(detail.posterPath),
                            contentDescription = detail.title,
                            modifier = Modifier.width(120.dp).aspectRatio(2f / 3f),
                            contentScale = ContentScale.Crop,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(detail.overview, style = MaterialTheme.typography.bodyMedium)
                            detail.year?.let { Text("Year: $it") }
                            detail.runtimeMinutes?.let { Text("Runtime: $it min") }
                        }
                    }
                } else {
                    Text(detail.overview, style = MaterialTheme.typography.bodyMedium)
                    detail.year?.let { Text("Year: $it") }
                    detail.runtimeMinutes?.let { Text("Runtime: $it min") }
                }
                OutlinedButton(onClick = onToggleWatchlist, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.watchlisted) "Remove from watchlist" else "Add to watchlist")
                }
                OutlinedButton(
                    onClick = { showListPicker = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.add_to_list))
                }
                if (showListPicker) {
                    AddToListPickerDialog(
                        lists = userLists,
                        onDismiss = { showListPicker = false },
                        onAddToList = { list ->
                            onAddToList(list)
                            showListPicker = false
                        },
                        onCreateListAndAdd = { name ->
                            onCreateListAndAdd(name)
                            showListPicker = false
                        },
                    )
                }
                if (detail.mediaType == MediaType.TV) {
                    SeasonDropdown(
                        seasons = detail.seasons,
                        selectedSeason = state.selectedSeason,
                        onSelect = onSeasonChange,
                    )
                    state.episodes.forEach { episode ->
                        EpisodeCard(episode = episode, onPlay = {
                            onResolve(episode.seasonNumber, episode.episodeNumber)
                            onPlay(episode.seasonNumber, episode.episodeNumber)
                        })
                    }
                } else {
                    Button(
                        onClick = {
                            onResolve(0, 0)
                            onPlay(0, 0)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (state.resolving) "Resolving\u2026" else "Play") }
                }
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
                MediaRow(stringResource(R.string.more_like_this), detail.recommendations, onOpenDetail)
                notesSection()
            }
        }
    }
}
