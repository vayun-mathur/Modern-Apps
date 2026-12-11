package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.ui.R as UiR

private val COUNTRY_GRID_MIN_CELL = 280.dp
private val MIN_TOUCH_TARGET = 48.dp

/**
 * Pricing: searchable per-country rate catalog with the search field in the
 * app bar. Tapping a country expands it to show every carrier and its per-GB
 * price (cheapest first). Renders as a single-column list on phones and an
 * adaptive multi-column grid on medium and expanded screens.
 */
@Composable
fun PricingScreen(
    state: EsimUiState,
    onRefresh: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val trimmedQuery = query.trim()
    val expanded =
        rememberSaveable(
            saver =
                listSaver(
                    save = { it.toList() },
                    restore = { it.toMutableStateList() },
                ),
        ) { mutableStateListOf<String>() }
    val filtered =
        remember(state.rates, trimmedQuery) {
            if (trimmedQuery.isEmpty()) {
                state.rates
            } else {
                state.rates.filter {
                    it.countryName.contains(trimmedQuery, ignoreCase = true) ||
                        it.countryCode.contains(trimmedQuery, ignoreCase = true)
                }
            }
        }
    val showEmpty = filtered.isEmpty() && !(state.ratesRefreshing && trimmedQuery.isEmpty())
    val search =
        ScaffoldSearch(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(UiR.string.search),
        )
    val onToggle: (String) -> Unit = { code ->
        if (code in expanded) expanded.remove(code) else expanded.add(code)
    }

    if (isMediumWidth()) {
        WidePricingCatalog(
            search = search,
            isRefreshing = state.ratesRefreshing,
            onRefresh = onRefresh,
            showEmpty = showEmpty,
            trimmedQuery = trimmedQuery,
            filtered = filtered,
            expanded = expanded,
            onToggle = onToggle,
        )
    } else {
        LazyListScaffold(
            search = search,
            isRefreshing = state.ratesRefreshing,
            onRefresh = onRefresh,
            horizontalPadding = 8.dp,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (showEmpty) {
                item(key = "pricing-empty") {
                    PricingEmptyState(
                        trimmedQuery = trimmedQuery,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            }
            filtered.forEach { rate ->
                item(key = "country-${rate.countryCode}") {
                    CountryRateCard(
                        rate = rate,
                        isExpanded = rate.countryCode in expanded,
                        onToggle = { onToggle(rate.countryCode) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WidePricingCatalog(
    search: ScaffoldSearch,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    showEmpty: Boolean,
    trimmedQuery: String,
    filtered: List<RateDto>,
    expanded: List<String>,
    onToggle: (String) -> Unit,
) {
    val margin = paneContentMargin()
    val layoutDirection = LocalLayoutDirection.current
    AppScaffold(
        title = stringResource(R.string.pricing_title),
        search = search,
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
    ) { padding ->
        if (showEmpty) {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                Box(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    PricingEmptyState(
                        trimmedQuery = trimmedQuery,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = adaptiveGridCells(COUNTRY_GRID_MIN_CELL),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = padding.calculateStartPadding(layoutDirection) + margin,
                        end = padding.calculateEndPadding(layoutDirection) + margin,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 16.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = filtered, key = { "country-${it.countryCode}" }) { rate ->
                    CountryRateCard(
                        rate = rate,
                        isExpanded = rate.countryCode in expanded,
                        onToggle = { onToggle(rate.countryCode) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PricingEmptyState(
    trimmedQuery: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liveModifier = modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (trimmedQuery.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.no_rates_yet),
            modifier = liveModifier,
            message = stringResource(R.string.rates_load_failed),
            icon = { IconSim() },
            action = {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier.defaultMinSize(minHeight = MIN_TOUCH_TARGET),
                ) {
                    Text(
                        stringResource(UiR.string.retry),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        )
    } else {
        EmptyState(
            title = stringResource(R.string.no_matches),
            modifier = liveModifier,
            message = stringResource(R.string.no_matches_hint),
            icon = { IconSim() },
        )
    }
}
