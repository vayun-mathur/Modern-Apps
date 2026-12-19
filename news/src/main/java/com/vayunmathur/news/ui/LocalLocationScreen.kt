package com.vayunmathur.news.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.news.R
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.platform.NewsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Local news location picker: a manual preference, never device
 * location. The searchable list is the country -> region/city hierarchy
 * derived from the catalog's LOCAL sources ([SourceCatalog.groupedLocalRegions]);
 * typing a place name that is not in the list offers it verbatim as a free-text
 * location. Picking (or clearing) persists via NewsPrefs and returns to the
 * previous screen.
 */
@Composable
fun LocalLocationScreen(
    viewModel: NewsViewModel,
    onBack: () -> Unit,
) {
    val current by viewModel.localLocation.collectAsStateWithLifecycle()
    val groupedRegions by produceState<List<Pair<String, List<String>>>?>(initialValue = null) {
        value = withContext(Dispatchers.Default) { SourceCatalog.groupedLocalRegions }
    }
    LocalLocationContent(
        current = current,
        groupedRegions = groupedRegions ?: emptyList(),
        isLoadingRegions = groupedRegions == null,
        onSelect = { location ->
            viewModel.setLocalLocation(location)
            onBack()
        },
        onBack = onBack,
    )
}

/**
 * Stateless location-picker body behind [LocalLocationScreen]: the current
 * preference and the pick callback are parameters, so Compose previews
 * (src/screenshotTest) render the real screen from literal fixtures with no
 * ViewModel or DataStore. The search query survives rotation and process death
 * via [rememberSaveable] — the *selection* is the callback, never held state
 * in a parent.
 */
@Composable
internal fun LocalLocationContent(
    current: String?,
    onSelect: (String?) -> Unit,
    onBack: () -> Unit,
    groupedRegions: List<Pair<String, List<String>>> = SourceCatalog.groupedLocalRegions,
    isLoadingRegions: Boolean = false,
    initialQuery: String = "",
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val trimmed = query.trim()
    val grouped =
        remember(groupedRegions, trimmed) {
            if (trimmed.isEmpty()) {
                groupedRegions
            } else {
                groupedRegions.mapNotNull { (country, regions) ->
                    val matches = regions.filter { it.contains(trimmed, ignoreCase = true) }
                    if (matches.isEmpty()) null else country to matches
                }
            }
        }
    val exactOffered =
        remember(grouped, trimmed) {
            trimmed.isNotEmpty() &&
                grouped.any { (_, regions) -> regions.any { it.equals(trimmed, ignoreCase = true) } }
        }
    AppScaffold(
        title = stringResource(R.string.local_location_title),
        onNavigateBack = onBack,
        isRefreshing = isLoadingRegions,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.search),
            ),
    ) { padding ->
        if (!isLoadingRegions && current == null && grouped.isEmpty() && trimmed.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.local_location_empty),
                modifier = Modifier.padding(padding),
            )
            return@AppScaffold
        }
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item(key = "title") {
                    Text(
                        stringResource(R.string.local_location_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .semantics { heading() },
                    )
                }
                if (current != null) {
                    item {
                        ListItem(
                            headlineContent = {
                                Text(
                                    stringResource(R.string.local_location_current, current),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                Text(
                                    stringResource(R.string.local_location_clear),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = { IconClear(contentDescription = null) },
                            modifier = Modifier.clickable { onSelect(null) },
                        )
                    }
                }
                if (trimmed.isNotEmpty() && !exactOffered) {
                    item {
                        ListItem(
                            headlineContent = {
                                Text(
                                    stringResource(R.string.local_location_use_typed, trimmed),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { onSelect(trimmed) },
                        )
                    }
                }
                grouped.forEach { (country, regions) ->
                    if (country.isNotEmpty()) {
                        item(key = "country-$country") {
                            Text(
                                country,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier =
                                    Modifier
                                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
                                        .semantics { heading() },
                            )
                        }
                    }
                    items(regions, key = { it }) { region ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    region,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { onSelect(region) },
                        )
                    }
                }
            }
        }
    }
}
