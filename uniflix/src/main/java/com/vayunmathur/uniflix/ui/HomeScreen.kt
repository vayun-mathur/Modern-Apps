package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.platform.HomeUiState
import com.vayunmathur.library.ui.R as UiR

/** Home tab: trending/top-rated rows. Movies/Series/Lists/History are bottom-bar tabs. */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpenDetail: (MediaItem) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAddons: () -> Unit,
) {
    val searchLabel = stringResource(UiR.string.search)
    val addonsLabel = stringResource(R.string.stream_addons)
    AppScaffold(
        isRefreshing = state.loading,
        refreshEnabled = false,
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(
                onClick = onOpenSearch,
                modifier = Modifier.semantics { contentDescription = searchLabel },
            ) { IconSearch() }
            IconButton(
                onClick = onOpenAddons,
                modifier = Modifier.semantics { contentDescription = addonsLabel },
            ) { IconWidgets() }
        },
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = 1080.dp) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                HomeRow(
                    stringResource(R.string.trending_movies),
                    state.trendingMovies,
                    state.trendingMoviesError,
                    onOpenDetail,
                )
                HomeRow(
                    stringResource(R.string.trending_series),
                    state.trendingTv,
                    state.trendingTvError,
                    onOpenDetail,
                )
                HomeRow(
                    stringResource(R.string.top_rated_movies),
                    state.topMovies,
                    state.topMoviesError,
                    onOpenDetail,
                )
                HomeRow(
                    stringResource(R.string.top_rated_series),
                    state.topTv,
                    state.topTvError,
                    onOpenDetail,
                )
            }
        }
    }
}

/** One home section: posters, or its own error when that row alone failed. */
@Composable
private fun HomeRow(
    title: String,
    items: List<MediaItem>,
    error: String?,
    onOpenDetail: (MediaItem) -> Unit,
) {
    if (items.isNotEmpty()) {
        MediaRow(title, items, onOpenDetail)
        return
    }
    if (error != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text("$title failed to load: $error", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
