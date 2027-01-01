package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconRestaurant
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin

private val CUISINE_FILTERS =
    listOf(
        "Mexican" to R.string.cuisine_mexican,
        "Pizza" to R.string.cuisine_pizza,
        "Sushi" to R.string.cuisine_sushi,
        "Burgers" to R.string.cuisine_burgers,
        "Thai" to R.string.cuisine_thai,
        "Indian" to R.string.cuisine_indian,
    )

private val DIETARY_FILTERS =
    listOf(
        "vegetarian" to R.string.dietary_vegetarian,
        "vegan" to R.string.dietary_vegan,
        "gluten_free" to R.string.dietary_gluten_free,
    )

/** Stateless restaurant discovery and search screen for [HomeScreen] and screenshot previews. */
@Composable
fun HomeContent(
    establishments: List<FoodEstablishmentSummary>,
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    locationDisplay: String = "",
    selectedCuisine: String? = null,
    onCuisineSelect: (String) -> Unit = {},
    selectedDietary: List<String> = emptyList(),
    onDietaryToggle: (String) -> Unit = {},
    highRatedOnly: Boolean = false,
    onHighRatedToggle: () -> Unit = {},
    loading: Boolean = false,
    noAddress: Boolean = false,
    errorMessage: String? = null,
    onRefresh: () -> Unit = {},
    onOpenLocation: () -> Unit = {},
    onEstablishmentClick: (String) -> Unit = {},
) {
    val margin = paneContentMargin()
    val focusManager = LocalFocusManager.current
    AppScaffold(
        title = "",
        isRefreshing = loading,
        onRefresh = onRefresh,
        search =
            ScaffoldSearch(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = stringResource(R.string.search),
                onSearch = {
                    focusManager.clearFocus()
                    onSearch()
                },
            ),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (locationDisplay.isNotBlank() && !noAddress) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        IconLocationOn(
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = locationDisplay,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = onOpenLocation) {
                        Text(stringResource(R.string.change_location))
                    }
                }
            }
            if (!noAddress) {
                DiscoverFilterRow(
                    selectedCuisine = selectedCuisine,
                    onCuisineSelect = onCuisineSelect,
                    selectedDietary = selectedDietary,
                    onDietaryToggle = onDietaryToggle,
                    highRatedOnly = highRatedOnly,
                    onHighRatedToggle = onHighRatedToggle,
                    horizontalMargin = margin,
                )
            }
            when {
                loading -> Box(Modifier.fillMaxSize())
                noAddress ->
                    EmptyState(
                        title = stringResource(R.string.set_your_address),
                        message = stringResource(R.string.add_an_address_in_location_to_see_nearby),
                        icon = { IconLocationOn() },
                        action = {
                            Button(onClick = onOpenLocation) {
                                Text(stringResource(R.string.add_location))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                errorMessage != null ->
                    ErrorState(
                        title = stringResource(R.string.search_failed),
                        message = errorMessage,
                        retryLabel = stringResource(R.string.retry),
                        onRetry = onRefresh,
                        modifier = Modifier.fillMaxSize(),
                    )
                establishments.isEmpty() ->
                    EmptyState(
                        title = stringResource(R.string.no_restaurants_found),
                        message = stringResource(R.string.check_your_connection_or_try_again_later),
                        icon = { IconRestaurant() },
                        modifier = Modifier.fillMaxSize(),
                    )
                else ->
                    LazyVerticalGrid(
                        columns = adaptiveGridCells(minCellSize = 300.dp),
                        contentPadding = PaddingValues(horizontal = margin, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(establishments, key = { it.id.ifBlank { it.name } }) { establishment ->
                            EstablishmentCard(establishment) { onEstablishmentClick(establishment.id) }
                        }
                    }
            }
        }
    }
}

@Composable
private fun DiscoverFilterRow(
    selectedCuisine: String?,
    onCuisineSelect: (String) -> Unit,
    selectedDietary: List<String>,
    onDietaryToggle: (String) -> Unit,
    highRatedOnly: Boolean,
    onHighRatedToggle: () -> Unit,
    horizontalMargin: androidx.compose.ui.unit.Dp,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = horizontalMargin, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = highRatedOnly,
            onClick = onHighRatedToggle,
            label = { Text(stringResource(R.string.filter_top_rated)) },
        )
        DIETARY_FILTERS.forEach { (wire, labelRes) ->
            FilterChip(
                selected = wire in selectedDietary,
                onClick = { onDietaryToggle(wire) },
                label = { Text(stringResource(labelRes)) },
            )
        }
        CUISINE_FILTERS.forEach { (wire, labelRes) ->
            FilterChip(
                selected = selectedCuisine == wire,
                onClick = { onCuisineSelect(wire) },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }
}
