package com.vayunmathur.news.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconNewspaper
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.platform.NewsViewModel
import androidx.compose.foundation.lazy.grid.items as gridItems

/**
 * Merged story feed with category chips and pull-to-refresh. Every
 * story — multi-source or singleton — is a story card ordered by
 * descending source count, then newest first. Every source is always
 * in the corpus; chips are the categories of all sources (plus the
 * current selection, so it stays tappable). Feed controls hide while
 * searching — search keeps its relevance order. Selecting a category
 * also narrows search results (see NewsViewModel.searchResults).
 */
@Composable
fun FeedScreen(
    viewModel: NewsViewModel,
    onOpenArticle: (String) -> Unit = {},
    onOpenSaved: () -> Unit,
    onOpenStory: (String) -> Unit = { onOpenArticle(it) },
    onOpenSettings: () -> Unit = {},
) {
    val stories by viewModel.stories.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val refreshFailed by viewModel.refreshFailed.collectAsStateWithLifecycle()
    val categoryFilter by viewModel.categoryFilter.collectAsStateWithLifecycle()
    val bookmarkedUrls by viewModel.bookmarkedUrls.collectAsStateWithLifecycle()
    val localLocation by viewModel.localLocation.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchStories by viewModel.searchStories.collectAsStateWithLifecycle()
    val corpusNotEmpty by viewModel.corpusNotEmpty.collectAsStateWithLifecycle()
    FeedContent(
        corpusNotEmpty = corpusNotEmpty,
        stories = stories,
        searchStories = searchStories,
        bookmarkedUrls = bookmarkedUrls,
        isRefreshing = isRefreshing,
        refreshFailed = refreshFailed,
        categoryFilter = categoryFilter,
        localLocation = localLocation,
        searchQuery = searchQuery,
        onSearchQueryChange = viewModel::setSearchQuery,
        onRefresh = viewModel::refresh,
        onCategoryFilterChange = viewModel::setCategoryFilter,
        onToggleBookmarkUrl = { url -> viewModel.toggleBookmarkByUrl(url) },
        onOpenSaved = onOpenSaved,
        onOpenStory = onOpenStory,
        onOpenSettings = onOpenSettings,
    )
}

/**
 * Stateless feed body behind [FeedScreen]: every value is a parameter, so Compose
 * previews (src/screenshotTest) render the real screen from literal fixtures with
 * no ViewModel, database or network.
 */
@Composable
internal fun FeedContent(
    stories: List<Story>,
    // True when the unfiltered corpus has stories: an empty feed then
    // means the device-language filter hid everything, not no data.
    corpusNotEmpty: Boolean = false,
    searchStories: List<Story>,
    cachedByUrl: Map<String, CachedArticle> = emptyMap(),
    bookmarkedUrls: Set<String>? = null,
    isRefreshing: Boolean,
    refreshFailed: Boolean,
    categoryFilter: NewsCategory?,
    localLocation: String?,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onCategoryFilterChange: (NewsCategory?) -> Unit,
    onToggleBookmark: (CachedArticle) -> Unit = {},
    onToggleBookmarkUrl: ((String) -> Unit)? = null,
    onOpenSaved: () -> Unit,
    onOpenStory: (String) -> Unit,
    onOpenSettings: () -> Unit,
    chipListState: LazyListState = rememberLazyListState(),
) {
    val searching = searchQuery.isNotBlank()
    val shownStories = if (searching) searchStories else stories
    AppScaffold(
        // The search field IS the top app bar (no "News" title): declared
        // through the scaffold's search parameter, which renders the field
        // in the bar's title slot — the ListPage / notes / contacts placement.
        title = "",
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder = stringResource(R.string.search),
            ),
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        actions = {
            IconButton(onClick = onOpenSaved) { IconBookmark() }
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ExpandVisibility(visible = !searching) {
                // Category chips (single-select, "All" = no category filter).
                LazyRow(
                    state = chipListState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        FilterChip(
                            selected = categoryFilter == null,
                            onClick = { onCategoryFilterChange(null) },
                            label = {
                                Text(
                                    stringResource(R.string.feed_all_categories),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                    items(NewsCategory.entries) { category ->
                        // The Local chip indicates the chosen location, if any.
                        val label =
                            if (category == NewsCategory.LOCAL && !localLocation.isNullOrBlank()) {
                                stringResource(
                                    R.string.feed_local_with_location,
                                    localLocation.substringBefore(",").trim(),
                                )
                            } else {
                                categoryLabel(category)
                            }
                        FilterChip(
                            selected = categoryFilter == category,
                            onClick = { onCategoryFilterChange(category) },
                            label = {
                                Text(
                                    label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
            if (refreshFailed && !searching) {
                Text(
                    stringResource(R.string.feed_refresh_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (shownStories.isEmpty() && !isRefreshing) {
                // Local is honest when empty: no location set, or a set
                // location with no matching downloaded sources — never a
                // silent fall-back to national/world/other-local news.
                val activeLocalLocation = localLocation?.takeIf { it.isNotBlank() }
                val needsLocation =
                    !searching &&
                        categoryFilter == NewsCategory.LOCAL &&
                        activeLocalLocation == null
                val emptyText =
                    when {
                        searching -> stringResource(R.string.feed_search_empty)
                        needsLocation -> stringResource(R.string.feed_local_no_location)
                        categoryFilter == NewsCategory.LOCAL && activeLocalLocation != null ->
                            stringResource(R.string.feed_local_empty, activeLocalLocation)
                        corpusNotEmpty && categoryFilter == null ->
                            stringResource(R.string.feed_empty_languages)
                        else -> stringResource(R.string.feed_empty)
                    }
                EmptyState(
                    title = emptyText,
                    modifier = Modifier.weight(1f),
                    icon = {
                        when {
                            searching -> IconSearch()
                            categoryFilter == NewsCategory.LOCAL -> IconLocationOn()
                            else -> IconNewspaper()
                        }
                    },
                    action =
                        if (needsLocation) {
                            {
                                Button(onClick = onOpenSettings) {
                                    Text(stringResource(R.string.feed_local_open_settings))
                                }
                            }
                        } else {
                            null
                        },
                )
            } else if (isMediumWidth()) {
                // Wide windows get story cards in as many ~280dp columns as fit
                // (in the two-pane list pane that collapses back to one column);
                // phones keep the single-column list. Same rows, same actions.
                LazyVerticalGrid(
                    columns = adaptiveGridCells(280.dp),
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    gridItems(shownStories, key = { it.id }, contentType = { "story" }) { story ->
                        val repUrl = story.representative.url
                        val representativeCached = if (bookmarkedUrls == null) cachedByUrl[repUrl] else null
                        val isBookmarked =
                            if (bookmarkedUrls !=
                                null
                            ) {
                                repUrl in bookmarkedUrls
                            } else {
                                representativeCached?.bookmarked == true
                            }
                        StoryRow(
                            story = story,
                            bookmarked = isBookmarked,
                            onClick = { onOpenStory(story.id) },
                            onToggleBookmark = {
                                if (onToggleBookmarkUrl != null) {
                                    onToggleBookmarkUrl(repUrl)
                                } else if (representativeCached != null) {
                                    onToggleBookmark(representativeCached)
                                }
                            },
                            bookmarkEnabled = onToggleBookmarkUrl != null || representativeCached != null,
                        )
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f).fillMaxSize()) {
                    items(shownStories, key = { it.id }, contentType = { "story" }) { story ->
                        val repUrl = story.representative.url
                        val representativeCached = if (bookmarkedUrls == null) cachedByUrl[repUrl] else null
                        val isBookmarked =
                            if (bookmarkedUrls !=
                                null
                            ) {
                                repUrl in bookmarkedUrls
                            } else {
                                representativeCached?.bookmarked == true
                            }
                        StoryRow(
                            story = story,
                            bookmarked = isBookmarked,
                            onClick = { onOpenStory(story.id) },
                            onToggleBookmark = {
                                if (onToggleBookmarkUrl != null) {
                                    onToggleBookmarkUrl(repUrl)
                                } else if (representativeCached != null) {
                                    onToggleBookmark(representativeCached)
                                }
                            },
                            bookmarkEnabled = onToggleBookmarkUrl != null || representativeCached != null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun categoryLabel(category: NewsCategory): String =
    when (category) {
        NewsCategory.WORLD -> stringResource(R.string.category_world)
        NewsCategory.US -> stringResource(R.string.category_us)
        NewsCategory.TECHNOLOGY -> stringResource(R.string.category_technology)
        NewsCategory.SCIENCE -> stringResource(R.string.category_science)
        NewsCategory.LOCAL -> stringResource(R.string.category_local)
    }
