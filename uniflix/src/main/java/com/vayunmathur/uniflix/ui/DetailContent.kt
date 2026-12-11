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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.TmdbImageUrl
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.DetailUiState
import com.vayunmathur.uniflix.ui.dialogs.AddToListPickerDialog

// DIALOG LOCAL EXCEPTION: the add-to-list picker files this screen's current
// detail title into the live user-lists flow supplied by the host; both are
// in-memory screen state that cannot be serialised into a Route's arguments,
// so the picker stays local to the detail screen.
/**
 * Stateless detail body: hero art, overview, seasons/episodes, watchlist,
 * resolve and recommendations. On expanded widths, poster/metadata/actions sit
 * beside the overview and episodes pane. The notes section is a slot because
 * it reads the local repository; [DetailScreen] supplies it and captures pass
 * none.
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
    var showListPicker by rememberSaveable { mutableStateOf(false) }
    val detail = state.detail
    val expanded = isExpandedWidth()
    AppScaffold(
        title = detail?.title ?: "Detail",
        onNavigateBack = onBack,
        isRefreshing = state.loading,
    ) { padding ->
        DesktopMaxWidthContainer(
            Modifier.padding(padding),
            maxWidth = if (expanded) 1080.dp else 720.dp,
        ) {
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
            if (expanded) {
                ExpandedDetailBody(
                    detail = detail,
                    state = state,
                    onSeasonChange = onSeasonChange,
                    onToggleWatchlist = onToggleWatchlist,
                    onOpenListPicker = { showListPicker = true },
                    onPlay = onPlay,
                    onResolve = onResolve,
                    onOpenDetail = onOpenDetail,
                    onOpenAddons = onOpenAddons,
                    notesSection = notesSection,
                )
            } else {
                CompactDetailBody(
                    detail = detail,
                    state = state,
                    onSeasonChange = onSeasonChange,
                    onToggleWatchlist = onToggleWatchlist,
                    onOpenListPicker = { showListPicker = true },
                    onPlay = onPlay,
                    onResolve = onResolve,
                    onOpenDetail = onOpenDetail,
                    onOpenAddons = onOpenAddons,
                    notesSection = notesSection,
                )
            }
        }
    }
}

@Composable
private fun CompactDetailBody(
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
        DetailActionButtons(
            detail = detail,
            state = state,
            onToggleWatchlist = onToggleWatchlist,
            onOpenListPicker = onOpenListPicker,
            onPlay = onPlay,
            onResolve = onResolve,
            includeMoviePlay = false,
        )
        if (detail.mediaType == MediaType.TV) {
            SeasonDropdown(
                seasons = detail.seasons,
                selectedSeason = state.selectedSeason,
                onSelect = onSeasonChange,
            )
            state.episodes.forEach { episode ->
                EpisodeCard(
                    episode = episode,
                    onPlay = {
                        onResolve(episode.seasonNumber, episode.episodeNumber)
                        onPlay(episode.seasonNumber, episode.episodeNumber)
                    },
                )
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
        DetailStatusBanners(state = state, onOpenAddons = onOpenAddons)
        MediaRow(stringResource(R.string.more_like_this), detail.recommendations, onOpenDetail)
        notesSection()
    }
}
