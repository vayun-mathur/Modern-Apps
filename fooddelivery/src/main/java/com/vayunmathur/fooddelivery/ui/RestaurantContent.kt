package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.MerchantRewards
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import java.util.Locale

/**
 * The menu, with no API call of its own so it can be rendered from a `@Preview` — see
 * `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(FlowPreview::class)
@Composable
fun RestaurantContent(
    merchant: MerchantDetail?,
    loading: Boolean = false,
    rewards: MerchantRewards? = null,
    onJoinLoyalty: (String) -> Unit = {},
    onLeaveLoyalty: () -> Unit = {},
    onBack: () -> Unit = {},
    onAddItem: (MenuItem, List<SelectedModifier>) -> Unit = { _, _ -> },
    onCustomizeItem: (MenuItem) -> Unit = {},
    initialQuery: String = "",
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    // The field itself stays instant; the menu is only re-filtered once typing settles, so a
    // keystroke no longer re-walks and re-sorts every category.
    var appliedQuery by rememberSaveable { mutableStateOf(initialQuery) }
    LaunchedEffect(Unit) {
        snapshotFlow { query }.debounce(FILTER_DEBOUNCE_MS).collect { appliedQuery = it }
    }
    val margin = paneContentMargin()

    AppScaffold(
        title = merchant?.name ?: "",
        onNavigateBack = onBack,
        isRefreshing = loading,
        search =
            if (loading || merchant == null) {
                null
            } else {
                ScaffoldSearch(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.search),
                )
            },
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (merchant == null) {
            EmptyState(
                title = stringResource(R.string.restaurant_not_found),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            val m = merchant
            val q = appliedQuery.trim()
            // Rebuilding the id index and the filtered menu on every recomposition is what made
            // typing in the search field lag, so both are kept until their inputs change.
            val itemsById = remember(m.items) { m.items.associateBy { it.id } }
            val activeCategories =
                remember(m.categories) {
                    m.categories.filter { it.isActive }.sortedBy { it.sortOrder }
                }
            val sections =
                remember(m.items, m.categories, q) {
                    activeCategories.mapNotNull { category ->
                        val categoryItems =
                            category.itemIds
                                .mapNotNull { itemsById[it] }
                                .filter {
                                    it.isAvailable &&
                                        it.isInStock &&
                                        (
                                            q.isEmpty() ||
                                                it.name.contains(q, ignoreCase = true) ||
                                                it.description.contains(q, ignoreCase = true)
                                        )
                                }
                        if (categoryItems.isEmpty()) null else category to categoryItems
                    }
                }

            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 320.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(padding),
            ) {
                if (m.imageUrl.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box {
                            AsyncImage(
                                model = m.imageUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 280.dp)
                                        .aspectRatio(16f / 9f)
                                        .sharedContainer("food-merchant-${m.id}"),
                            )
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(horizontal = margin, vertical = 16.dp)) {
                        Text(
                            m.name,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .semantics { heading() }
                                    .sharedText("food-merchant-name-${m.id}"),
                        )
                        if (m.merchantTags.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                m.merchantTags.joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.sharedText("food-merchant-tags-${m.id}"),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if ((m.averageRating ?: 0.0) > 0) {
                                val ratingText = "%.1f".format(Locale.US, m.averageRating)
                                val count = m.totalRatings ?: 0
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier =
                                        Modifier.semantics(mergeDescendants = true) {
                                            contentDescription = "Rated $ratingText stars, $count ratings"
                                        },
                                ) {
                                    IconStar(
                                        Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(2.dp))
                                    Text(
                                        "$ratingText ($count)",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            if (m.nextOpenWindow.isNotEmpty()) {
                                Text(
                                    m.nextOpenWindow,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            if ((m.rewardsPercentage ?: 0.0) > 0) {
                                Text(
                                    stringResource(R.string.back, (m.rewardsPercentage?.toInt()).toString()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    MerchantRewardsCard(
                        rewards = rewards,
                        onJoin = onJoinLoyalty,
                        onLeave = onLeaveLoyalty,
                        horizontalMargin = margin,
                    )
                }

                if (sections.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            if (q.isNotEmpty()) {
                                stringResource(R.string.no_menu_items_match, q)
                            } else {
                                stringResource(R.string.no_menu_items)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = margin, vertical = 16.dp),
                        )
                    }
                }

                sections.forEach { (category, categoryItems) ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            HorizontalDivider(Modifier.padding(horizontal = margin))
                            Spacer(Modifier.height(12.dp))
                            Text(
                                category.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier =
                                    Modifier
                                        .padding(horizontal = margin)
                                        .semantics { heading() },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    // An item can sit in more than one category, so the key has to include the
                    // category to stay unique across the whole list.
                    items(categoryItems, key = { "${category.id}-${it.id}" }) { menuItem ->
                        MenuItemRow(menuItem, horizontalMargin = margin) {
                            if (menuItem.modifierGroups.isNotEmpty()) {
                                onCustomizeItem(menuItem)
                            } else {
                                onAddItem(menuItem, emptyList())
                            }
                        }
                    }
                }
            }
        }
    }
}
