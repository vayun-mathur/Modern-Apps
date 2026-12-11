package com.vayunmathur.travel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.travel.R
import com.vayunmathur.travel.network.StaySearchResultDto
import com.vayunmathur.travel.platform.StayResultsActions
import com.vayunmathur.travel.platform.StaySearchState

private val STAY_GRID_MIN_CELL = 320.dp

/**
 * The hotel list, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from. On expanded screens, hotel cards render in an adaptive grid instead
 * of full-width stretched rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StayResultsScreen(
    place: String,
    state: StaySearchState,
    actions: StayResultsActions,
) {
    val expanded = isExpandedWidth()
    val hasStatus = state.loading || state.error != null || (state.hasSearched && state.results.isEmpty())
    if (expanded) {
        AppScaffold(
            title = stringResource(R.string.hotels_in, place),
            onNavigateBack = { actions.back() },
            isRefreshing = state.loading,
        ) { padding ->
            val margin = paneContentMargin()
            LazyVerticalGrid(
                columns = adaptiveGridCells(STAY_GRID_MIN_CELL),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = margin, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                gridItems(state.results, key = { it.id }) { result ->
                    StayResultCard(result = result, inGrid = true) { actions.openStay(result) }
                }
                if (hasStatus) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        StatusBox(
                            loading = state.loading,
                            error = state.error,
                            isEmpty = state.hasSearched && state.results.isEmpty(),
                            emptyMessage = stringResource(R.string.no_hotels_found),
                        )
                    }
                }
            }
        }
        return
    }
    LazyListScaffold(
        isRefreshing = state.loading,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.hotels_in, place),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = { IconNavigation { actions.back() } },
            )
        },
    ) {
        items(state.results) { result ->
            StayResultCard(result = result, inGrid = false) { actions.openStay(result) }
        }
        if (hasStatus) {
            item {
                StatusBox(
                    loading = state.loading,
                    error = state.error,
                    isEmpty = state.hasSearched && state.results.isEmpty(),
                    emptyMessage = stringResource(R.string.no_hotels_found),
                )
            }
        }
    }
}

@Composable
private fun StayResultCard(
    result: StaySearchResultDto,
    inGrid: Boolean,
    onClick: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (inGrid) it else it.padding(horizontal = 16.dp, vertical = 4.dp) }
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Column {
            if (result.photoUrl.isNotBlank()) {
                AsyncImage(
                    model = result.photoUrl,
                    contentDescription = result.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .sharedContainer("travel-stay-photo-${result.id}"),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        result.name.ifBlank { stringResource(R.string.hotel) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.sharedText("travel-stay-name-${result.id}"),
                    )
                    Text(
                        starLabel(result.rating, result.reviewScore),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.sharedText("travel-stay-rating-${result.id}"),
                    )
                    if (result.address.isNotBlank()) {
                        Text(
                            result.address,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (result.amenities.isNotEmpty()) {
                        Text(
                            result.amenities.take(4).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.from), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        formatMoney(result.cheapestAmount, result.cheapestCurrency),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
