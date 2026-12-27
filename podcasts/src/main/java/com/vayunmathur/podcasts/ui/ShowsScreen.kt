package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconSubscriptions
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.ui.components.OfflineSearchBanner
import com.vayunmathur.podcasts.ui.components.ShowRow
import java.util.Locale

/** Subscribed shows, first-party Discover catalog, and optional 853k offline FTS5 search. */
@Composable
fun ShowsScreen(
    state: PodcastsUiState,
    onAction: (PodcastAction) -> Unit,
    onOpenShow: (String) -> Unit,
    onOpenAddRss: () -> Unit,
    launchers: PodcastsSafLaunchers,
) {
    val categories = extractCategories(state.allShows)
    val matching = filterShows(state.allShows, state.searchQuery, state.selectedCategory)
    val matchingIds = matching.mapTo(HashSet()) { it.id }
    val subscribed = matching.filter { it.subscribed }
    val discover = matching.filterNot { it.subscribed }
    val offlineExtra = state.offlineSearchResults.filterNot { it.id in matchingIds }

    AppScaffold(
        title = stringResource(R.string.tab_shows),
        search =
            ScaffoldSearch(
                query = state.searchQuery,
                onQueryChange = { onAction(PodcastAction.Search(it)) },
                placeholder = stringResource(R.string.search),
            ),
        isRefreshing = state.isRefreshing,
        onRefresh = { onAction(PodcastAction.Refresh) },
        actions = {
            IconButton(onClick = onOpenAddRss) { IconAdd() }
            OverflowMenu(icon = { IconMoreVert() }) {
                Item(
                    text = stringResource(R.string.add_rss_feed),
                    leadingIcon = { IconAdd() },
                    onClick = onOpenAddRss,
                )
                Item(
                    text = stringResource(R.string.import_opml),
                    leadingIcon = { IconUpload() },
                    onClick = launchers.onImportOpml,
                )
                Item(
                    text = stringResource(R.string.export_opml),
                    leadingIcon = { IconUpload() },
                    onClick = launchers.onExportOpml,
                )
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (categories.isNotEmpty()) {
                CategoryChipsRow(
                    categories = categories,
                    selected = state.selectedCategory,
                    onSelect = { onAction(PodcastAction.SelectCategory(it)) },
                )
            }
            OfflineSearchBanner(
                state = state.searchIndex,
                isSearching = state.searchQuery.isNotBlank(),
                onAction = onAction,
            )
            if (subscribed.isEmpty() && discover.isEmpty() && offlineExtra.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.shows_empty_title),
                    message = stringResource(R.string.shows_empty_message),
                    icon = { IconSubscriptions() },
                    action = {
                        FilledTonalButton(onClick = onOpenAddRss) {
                            Text(stringResource(R.string.add_rss_feed))
                        }
                    },
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (subscribed.isNotEmpty()) {
                        item(key = "hdr_sub") {
                            SectionHeading(stringResource(R.string.shows_subscribed_section))
                        }
                        items(subscribed, key = { "sub_${it.id}" }) { show ->
                            ShowRow(
                                show = show,
                                onOpen = { onOpenShow(show.id) },
                                onToggleSubscribe = { onAction(PodcastAction.SetSubscribed(show.id, it)) },
                            )
                        }
                    }
                    if (discover.isNotEmpty()) {
                        item(key = "hdr_disc") {
                            SectionHeading(stringResource(R.string.shows_discover_section))
                        }
                        items(discover, key = { "disc_${it.id}" }) { show ->
                            ShowRow(
                                show = show,
                                onOpen = { onOpenShow(show.id) },
                                onToggleSubscribe = { onAction(PodcastAction.SetSubscribed(show.id, it)) },
                            )
                        }
                    }
                    if (offlineExtra.isNotEmpty()) {
                        item(key = "hdr_offline") {
                            SectionHeading(stringResource(R.string.shows_offline_results_section))
                        }
                        items(offlineExtra, key = { "off_${it.id}" }) { show ->
                            ShowRow(
                                show = show,
                                onOpen = {
                                    onAction(PodcastAction.OpenOfflineShow(show))
                                    onOpenShow(show.id)
                                },
                                onToggleSubscribe = {
                                    onAction(PodcastAction.SetOfflineShowSubscribed(show, it))
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChipsRow(
    categories: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.all_categories)) },
            )
        }
        items(categories) { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(if (selected == category) null else category) },
                label = { Text(category) },
            )
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private fun extractCategories(shows: List<PodcastShow>): List<String> =
    shows
        .flatMap { it.categories.split(',') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .sorted()

private fun filterShows(
    shows: List<PodcastShow>,
    query: String,
    category: String?,
): List<PodcastShow> {
    val q = query.trim().lowercase(Locale.US)
    return shows.filter { show ->
        val matchesCategory =
            category == null ||
                show.categories
                    .split(',')
                    .any { it.trim().equals(category, ignoreCase = true) }
        val matchesQuery =
            q.isEmpty() ||
                show.title.lowercase(Locale.US).contains(q) ||
                show.author.lowercase(Locale.US).contains(q) ||
                show.categories.lowercase(Locale.US).contains(q)
        matchesCategory && matchesQuery
    }
}
