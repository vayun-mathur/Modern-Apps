package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType

/**
 * Stateless continue-watching body: saved positions, newest first. Split
 * out of [ContinueWatchingScreen] so screenshot captures render it from
 * literal entries.
 */
@Composable
fun ContinueWatchingContent(
    entries: List<ContinueWatchingEntry>,
    onBack: (() -> Unit)?,
    onResume: (ContinueWatchingEntry) -> Unit = {},
    hasLoaded: Boolean = true,
) {
    AppScaffold(
        title = stringResource(R.string.continue_watching),
        onNavigateBack = onBack,
        isRefreshing = !hasLoaded,
        refreshEnabled = false,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = 1080.dp) {
            if (!hasLoaded) return@DesktopMaxWidthContainer
            if (entries.isEmpty()) {
                Text(stringResource(R.string.nothing_in_progress), modifier = Modifier.padding(16.dp))
                return@DesktopMaxWidthContainer
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(120.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(entries, key = { it.key }) { entry ->
                    val mediaItem = MediaItem(
                        tmdbId = entry.tmdbId,
                        mediaType = if (entry.mediaType == "tv") MediaType.TV else MediaType.MOVIE,
                        title = entry.title,
                        posterPath = entry.posterPath,
                    )
                    MediaCard(
                        item = mediaItem,
                        onOpen = { onResume(entry) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
