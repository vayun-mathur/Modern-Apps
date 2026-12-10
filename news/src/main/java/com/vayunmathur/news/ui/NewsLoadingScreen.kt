package com.vayunmathur.news.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.news.R
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.SourceCatalog

/**
 * Startup loading screen for `Route.Loading`: keeps the feed search bar,
 * Saved/Settings toolbar actions, and category filter chips visible inside
 * [AppScaffold] with `isRefreshing = true` while leaving the feed body clean
 * (no empty-state text or skeleton boxes) until the initial Room cache lands.
 */
@Composable
fun NewsLoadingScreen(
    categoryFilter: NewsCategory? = null,
    localLocation: String? = null,
    onCategoryFilterChange: (NewsCategory?) -> Unit = {},
    onOpenSaved: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    AppScaffold(
        title = "",
        search = ScaffoldSearch(
            query = "",
            onQueryChange = {},
            placeholder = stringResource(UiR.string.search),
            modifier = Modifier.focusProperties { canFocus = false },
        ),
        isRefreshing = true,
        refreshEnabled = false,
        actions = {
            IconButton(onClick = onOpenSaved) { IconBookmark() }
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            val categories = (
                SourceCatalog.categoriesAmong(SourceCatalog.sources) +
                    listOfNotNull(categoryFilter)
                ).distinct()
                .sortedBy { it.ordinal }
            LazyRow(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                item {
                    FilterChip(
                        selected = categoryFilter == null,
                        onClick = { onCategoryFilterChange(null) },
                        label = { Text(stringResource(R.string.feed_all_categories)) },
                    )
                }
                items(categories) { category ->
                    val label = if (category == NewsCategory.LOCAL && localLocation != null) {
                        stringResource(
                            R.string.feed_local_with_location,
                            localLocation.substringBefore(",").trim(),
                        )
                    } else {
                        category.label
                    }
                    FilterChip(
                        selected = categoryFilter == category,
                        onClick = { onCategoryFilterChange(category) },
                        label = { Text(label) },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxSize())
        }
    }
}
