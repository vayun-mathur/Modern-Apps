package com.vayunmathur.news.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.news.R
import com.vayunmathur.news.domain.CuratedFeed
import com.vayunmathur.news.domain.NewsCategory

/**
 * Horizontal category + saved curated-feed chip bar for `FeedScreen`,
 * plus a compact query/edit strip when a curated feed is selected.
 */
@Composable
fun FeedCategoryBar(
    categoryFilter: NewsCategory?,
    localLocation: String?,
    curatedFeeds: List<CuratedFeed>,
    activeCuratedFeedId: String?,
    onCategoryFilterChange: (NewsCategory?) -> Unit,
    onSelectCuratedFeed: (String) -> Unit,
    onCreateCuratedFeed: () -> Unit,
    onEditCuratedFeed: (String) -> Unit,
    chipListState: LazyListState,
) {
    val activeCuratedFeed =
        if (activeCuratedFeedId != null) {
            curatedFeeds.firstOrNull { it.id == activeCuratedFeedId }
        } else {
            null
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            state = chipListState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "all") {
                FilterChip(
                    selected = categoryFilter == null && activeCuratedFeedId == null,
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
            items(NewsCategory.entries, key = { "cat:${it.name}" }) { category ->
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
                    selected = activeCuratedFeedId == null && categoryFilter == category,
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
            items(curatedFeeds, key = { "curated:${it.id}" }) { feed ->
                val selected = activeCuratedFeedId == feed.id
                FilterChip(
                    selected = selected,
                    onClick = { onSelectCuratedFeed(feed.id) },
                    label = {
                        Text(
                            feed.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            item(key = "curated:new") {
                AssistChip(
                    onClick = onCreateCuratedFeed,
                    leadingIcon = { IconAdd() },
                    label = {
                        Text(
                            stringResource(R.string.curated_feed_new_chip),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        if (activeCuratedFeed != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = activeCuratedFeed.query,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onEditCuratedFeed(activeCuratedFeed.id) }) {
                    IconEdit()
                    Text(
                        text = stringResource(R.string.curated_feed_edit_action),
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}
