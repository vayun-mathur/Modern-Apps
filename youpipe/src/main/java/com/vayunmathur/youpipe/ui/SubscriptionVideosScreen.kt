package com.vayunmathur.youpipe.ui
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.invisibleClickable
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.platform.SubscriptionFeedActions
import com.vayunmathur.youpipe.platform.SubscriptionFeedUiState

private const val SKELETON_ROW_COUNT = 8

@Composable
fun SubscriptionVideosScreen(
    state: SubscriptionFeedUiState,
    actions: SubscriptionFeedActions,
) {
    AppScaffold(topBar = {}) { paddingValues ->
        if (!state.isLoading && state.videos.isEmpty() && state.fetchProgress !in 0f..1f) {
            EmptyState(
                title = stringResource(R.string.empty_videos),
                modifier = Modifier.fillMaxSize().padding(paddingValues),
            )
            return@AppScaffold
        }
        if (isExpandedWidth() && !state.isLoading) {
            // Desktop: the feed fills the window with an adaptive grid instead of
            // stretching one column across it. Any active refresh bar spans full width.
            LazyVerticalGrid(
                columns = adaptiveGridCells(320.dp),
                modifier = Modifier.padding(paddingValues),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.fetchProgress in 0f..1f) {
                    item(key = "fetch-progress", span = { GridItemSpan(maxLineSpan) }) {
                        LinearProgressIndicator(
                            { state.fetchProgress },
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
                items(state.videos, key = { it.videoID }) { row ->
                    FeedVideoRow(
                        row = row,
                        openVideo = actions::openVideo,
                        titleSharedKey = "youpipe-video-title-${row.videoID}",
                    )
                }
            }
            return@AppScaffold
        }
        LazyColumn(Modifier.padding(paddingValues)) {
            if (state.fetchProgress in 0f..1f) {
                item {
                    LinearProgressIndicator({ state.fetchProgress }, modifier = Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            if (state.isLoading) {
                // Skeleton placeholders shown before the first DB emission arrives,
                // so the screen never looks frozen while the feed is loading.
                items(SKELETON_ROW_COUNT) {
                    VideoRowSkeleton()
                }
            } else {
                items(state.videos, key = { it.videoID }) { row ->
                    VideoRow(
                        row = row,
                        modifier = Modifier.invisibleClickable { actions.openVideo(row.videoID) },
                        titleSharedKey = "youpipe-video-title-${row.videoID}",
                    )
                }
            }
        }
    }
}
