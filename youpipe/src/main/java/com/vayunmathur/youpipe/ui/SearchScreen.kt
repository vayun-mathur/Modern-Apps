package com.vayunmathur.youpipe.ui

// SCAFFOLD SEARCH EXCEPTION: expandable Material3 SearchBar whose expanded overlay is the search-results/suggestions surface (see the raw-scaffold exception below)
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ExpandedFullScreenSearchBar
import androidx.compose.material3.SearchBar
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SearchBarDefaults
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.invisibleClickable
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.platform.SearchActions
import com.vayunmathur.youpipe.platform.SearchResultRow
import com.vayunmathur.youpipe.platform.SearchUiState
import kotlinx.coroutines.launch


/**
 * Stateless home screen.
 *
 * Everything the user taps inside the screen goes through [actions]. A preview can hand it a
 * freshly-remembered stack.
 */
@Composable
fun SearchScreen(
    state: SearchUiState,
    actions: SearchActions,
) {
    val searchBarState = rememberSearchBarState()
    val textFieldState = rememberTextFieldState(initialText = state.query)
    val scope = rememberCoroutineScope()

    fun collapseSearch() {
        scope.launch { searchBarState.animateToCollapsed() }
    }

    // Process-death recovery: rememberTextFieldState restores the typed query even
    // when a fresh ViewModel starts with an empty query. Seed the VM once rather than
    // wiping the restored input.
    LaunchedEffect(Unit) {
        val restored = textFieldState.text.toString()
        if (restored.isNotEmpty() && state.query.isEmpty()) {
            actions.setSearchQuery(restored)
        }
    }
    // Text field -> ViewModel: forward edits. Keyed on the query too so the
    // comparison never goes stale; the guard drops the initial emission.
    LaunchedEffect(textFieldState, state.query) {
        snapshotFlow { textFieldState.text.toString() }.collect { text ->
            if (text != state.query) actions.setSearchQuery(text)
        }
    }
    // ViewModel -> text field: reflect external query changes.
    LaunchedEffect(state.query) {
        if (state.query.isNotEmpty() && textFieldState.text.toString() != state.query) {
            textFieldState.setTextAndPlaceCursorAtEnd(state.query)
        }
    }

    val inputField: @Composable () -> Unit = {
        SearchBarDefaults.InputField(
            textFieldState = textFieldState,
            searchBarState = searchBarState,
            onSearch = { query ->
                val trimmed = query.trim()
                if (trimmed.isEmpty()) return@InputField
                // The field already holds `query`; make sure the ViewModel sees the
                // exact submitted text before submit reads it.
                actions.setSearchQuery(trimmed)
                // Only collapse when the submit actually navigated somewhere — a
                // plain search has to leave the overlay up to show its results.
                if (actions.submitSearch()) collapseSearch()
            },
            placeholder = { Text(stringResource(UiR.string.search)) },
        )
    }

    AppScaffold(
        isRefreshing = state.recommendations.isNotEmpty() && state.recommendationsLoading,
        refreshEnabled = false,
        topBar = {
            SearchBar(
                state = searchBarState,
                inputField = inputField,
                modifier = Modifier.statusBarsPadding().fillMaxWidth(),
            )
            ExpandedFullScreenSearchBar(
                state = searchBarState,
                inputField = inputField,
            ) {
                if (state.results.isNotEmpty() && isExpandedWidth()) {
                    LazyVerticalGrid(
                        columns = adaptiveGridCells(320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = state.results,
                            key = { searchResultKey(it) },
                            span = { item ->
                                when (item) {
                                    is SearchResultRow.Channel -> GridItemSpan(maxLineSpan)
                                    is SearchResultRow.Video -> GridItemSpan(1)
                                }
                            },
                        ) { item ->
                            when (item) {
                                is SearchResultRow.Video -> VideoRow(
                                    row = item.video,
                                    vertical = true,
                                    modifier = Modifier.clickable {
                                        collapseSearch()
                                        actions.openVideo(item.video.videoID)
                                    },
                                )
                                is SearchResultRow.Channel -> ChannelRow(item) {
                                    collapseSearch()
                                    actions.openChannel(item.channelID)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn {
                        if (state.results.isNotEmpty()) {
                            items(state.results, key = { searchResultKey(it) }) { item ->
                                when (item) {
                                    is SearchResultRow.Video -> VideoRow(
                                        row = item.video,
                                        modifier = Modifier.clickable {
                                            collapseSearch()
                                            actions.openVideo(item.video.videoID)
                                        },
                                    )
                                    is SearchResultRow.Channel -> ChannelRow(item) {
                                        collapseSearch()
                                        actions.openChannel(item.channelID)
                                    }
                                }
                            }
                        } else {
                            items(state.suggestions, key = { it }) { suggestion ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            textFieldState.setTextAndPlaceCursorAtEnd(suggestion)
                                            actions.setSearchQuery(suggestion)
                                            if (actions.submitSearch()) collapseSearch()
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = suggestion,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { paddingValues ->
        if (state.recommendations.isEmpty() && state.recommendationsLoading) {
            // No refresh in flight on this screen: progress text affordance.
            Box(Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.loading))
            }
        } else if (state.recommendations.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.empty_recommendations),
                modifier = Modifier.fillMaxSize().padding(paddingValues),
            )
        } else if (isExpandedWidth()) {
            FeedGrid(
                rows = state.recommendations,
                key = { it.videoID },
                modifier = Modifier.fillMaxSize().padding(paddingValues),
            ) { row ->
                FeedVideoRow(
                    row = row,
                    openVideo = actions::openVideo,
                    titleSharedKey = "youpipe-video-title-${row.videoID}",
                    overflowActions = listOf(
                        stringResource(R.string.action_not_interested) to { actions.notInterested(row.channelKey) },
                        stringResource(R.string.action_more_like_this) to { actions.moreLikeThis(row.channelKey) },
                        stringResource(R.string.action_pin_channel) to { actions.pinChannel(row.channelKey) },
                        stringResource(R.string.action_block_channel) to { actions.blockChannel(row.channelKey) },
                    ),
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
                items(state.recommendations, key = { it.videoID }) { row ->
                    VideoRow(
                        row = row,
                        modifier = Modifier.invisibleClickable { actions.openVideo(row.videoID) },
                        // Only the feed is keyed, not the search overlay above it: both are composed
                        // at once, and a video in each would give one key two origins.
                        titleSharedKey = "youpipe-video-title-${row.videoID}",
                        overflowActions = listOf(
                            stringResource(R.string.action_not_interested) to { actions.notInterested(row.channelKey) },
                            stringResource(R.string.action_more_like_this) to { actions.moreLikeThis(row.channelKey) },
                            stringResource(R.string.action_pin_channel) to { actions.pinChannel(row.channelKey) },
                            stringResource(R.string.action_block_channel) to { actions.blockChannel(row.channelKey) },
                        ),
                    )
                }
            }
        }
    }
}

private fun searchResultKey(item: SearchResultRow): String = when (item) {
    is SearchResultRow.Video -> "v-${item.video.videoID}"
    is SearchResultRow.Channel -> "c-${item.channelID}"
}
