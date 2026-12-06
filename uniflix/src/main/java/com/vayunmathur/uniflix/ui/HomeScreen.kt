package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.platform.HomeUiState

/** Home tab: trending/top-rated rows. Movies/Series/Lists/History are bottom-bar tabs. */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpenDetail: (MediaItem) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAddons: () -> Unit,
) {
    AppScaffold(
        isRefreshing = state.loading,
        title = "Uniflix",
        actions = {
            IconButton(onClick = onOpenSearch) { IconSearch() }
            IconButton(onClick = onOpenAddons) { IconWidgets() }
        },
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MediaRow("Trending movies", state.trendingMovies, onOpenDetail)
                MediaRow("Trending series", state.trendingTv, onOpenDetail)
                MediaRow("Top-rated movies", state.topMovies, onOpenDetail)
                MediaRow("Top-rated series", state.topTv, onOpenDetail)
            }
        }
    }
}
