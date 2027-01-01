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
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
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

/** Stateless restaurant menu screen for [RestaurantScreen] and screenshot previews. */
@OptIn(FlowPreview::class)
@Composable
fun RestaurantContent(
    menu: FoodEstablishmentMenuResponse?,
    loading: Boolean = false,
    errorMessage: String? = null,
    onBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onAddDish: (FoodDish) -> Unit = {},
    onCustomizeDish: (FoodDish) -> Unit = {},
    initialQuery: String = "",
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var appliedQuery by rememberSaveable { mutableStateOf(initialQuery) }
    LaunchedEffect(Unit) {
        snapshotFlow { query }.debounce(FILTER_DEBOUNCE_MS).collect { appliedQuery = it }
    }
    val margin = paneContentMargin()
    val establishment = menu?.establishment

    AppScaffold(
        title = establishment?.name.orEmpty(),
        onNavigateBack = onBack,
        isRefreshing = loading,
        onRefresh = onRefresh,
        search =
            if (loading || menu == null) {
                null
            } else {
                ScaffoldSearch(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.search),
                )
            },
    ) { padding ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(padding))
            errorMessage != null && menu == null ->
                ErrorState(
                    title = stringResource(R.string.restaurant_not_found),
                    message = errorMessage,
                    retryLabel = stringResource(R.string.retry),
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            menu == null ->
                EmptyState(
                    title = stringResource(R.string.restaurant_not_found),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            else -> {
                val est = menu.establishment
                val q = appliedQuery.trim()
                val sections =
                    remember(menu.categories, q) {
                        menu.categories.mapNotNull { category ->
                            val dishes =
                                category.dishes.filter { dish ->
                                    dish.available &&
                                        (
                                            q.isEmpty() ||
                                                dish.title.contains(q, ignoreCase = true) ||
                                                dish.description.contains(q, ignoreCase = true)
                                        )
                                }
                            if (dishes.isEmpty()) null else category to dishes
                        }
                    }

                LazyVerticalGrid(
                    columns = adaptiveGridCells(minCellSize = 320.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(padding),
                ) {
                    if (!est.imageUrl.isNullOrEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            AsyncImage(
                                model = est.imageUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 280.dp)
                                        .aspectRatio(16f / 9f)
                                        .sharedContainer("food-establishment-${est.id}"),
                            )
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EstablishmentHeader(est = est, horizontalMargin = margin)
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
                    sections.forEach { (category, dishes) ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                HorizontalDivider(Modifier.padding(horizontal = margin))
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    category.title,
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
                        items(dishes, key = { "${category.id}-${it.id}" }) { dish ->
                            DishRow(
                                dish = dish,
                                horizontalMargin = margin,
                                onAdd = {
                                    if (dish.hasModifiers || dish.modifierGroups.isNotEmpty()) {
                                        onCustomizeDish(dish)
                                    } else {
                                        onAddDish(dish)
                                    }
                                },
                                onCustomize = { onCustomizeDish(dish) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EstablishmentHeader(
    est: com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary,
    horizontalMargin: androidx.compose.ui.unit.Dp,
) {
    Column(Modifier.padding(horizontal = horizontalMargin, vertical = 16.dp)) {
        Text(
            est.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .semantics { heading() }
                    .sharedText("food-establishment-name-${est.id}"),
        )
        val tags =
            listOfNotNull(
                est.cuisine.ifBlank { null },
                est.priceLevel?.ifBlank { null },
            ).joinToString(" · ")
        if (tags.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                tags,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("food-establishment-tags-${est.id}"),
            )
        }
        if (est.address.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                est.address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val rating = est.rating
            if (rating != null && rating > 0.0) {
                val ratingText = "%.1f".format(Locale.US, rating)
                val count = est.reviewCount ?: 0L
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier.semantics(mergeDescendants = true) {
                            contentDescription = "Rated $ratingText stars, $count ratings"
                        },
                ) {
                    IconStar(Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(2.dp))
                    Text(
                        if (count > 0L) "$ratingText ($count)" else ratingText,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (est.deliveryEtaText.isNotBlank()) {
                Text(
                    est.deliveryEtaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (!est.isOpen) {
                Text(
                    stringResource(R.string.closed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
