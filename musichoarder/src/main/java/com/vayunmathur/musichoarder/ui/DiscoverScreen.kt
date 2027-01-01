package com.vayunmathur.musichoarder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.domain.CollectionKind
import com.vayunmathur.musichoarder.domain.SearchScope
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.platform.HoarderUiState
import com.vayunmathur.musichoarder.ui.components.SearchResultRow

/** Search & URL discovery tab for finding Songs, Albums, Playlists, and Artists on YouTube Music. */
@Composable
fun DiscoverScreen(
    state: HoarderUiState,
    onAction: (HoarderAction) -> Unit,
    onOpenCollection: (browseId: String, title: String, kind: CollectionKind) -> Unit,
    onOpenPasteUrl: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        search =
            ScaffoldSearch(
                query = state.searchQuery,
                onQueryChange = { onAction(HoarderAction.UpdateSearchQuery(it)) },
                placeholder = stringResource(R.string.search),
                onSearch = { onAction(HoarderAction.SubmitSearch) },
            ),
        isRefreshing = state.isSearching,
        onRefresh = { onAction(HoarderAction.SubmitSearch) },
        refreshEnabled = state.searchQuery.isNotBlank(),
        actions = {
            IconButton(onClick = onOpenPasteUrl) { IconLink() }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ScopeChipRow(
                selected = state.searchScope,
                onSelect = { onAction(HoarderAction.SelectSearchScope(it)) },
            )
            state.searchError?.let { error ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            when {
                state.searchResults.isNotEmpty() ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(state.searchResults, key = { "${it.javaClass.simpleName}:${it.id}" }) { item ->
                            SearchResultRow(
                                item = item,
                                onDownloadTrack = { onAction(HoarderAction.DownloadTrack(it)) },
                                onOpenCollection = onOpenCollection,
                            )
                        }
                    }
                state.searchQuery.isNotBlank() && !state.isSearching ->
                    EmptyState(
                        title = stringResource(R.string.discover_no_results),
                        icon = { IconSearch() },
                    )
                else ->
                    EmptyState(
                        title = stringResource(R.string.discover_empty_title),
                        message = stringResource(R.string.discover_empty_message),
                        icon = { IconSearch() },
                        action = {
                            FilledTonalButton(onClick = onOpenPasteUrl) {
                                Text(stringResource(R.string.paste_url))
                            }
                        },
                    )
            }
        }
    }
}

@Composable
private fun ScopeChipRow(
    selected: SearchScope,
    onSelect: (SearchScope) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(SearchScope.entries) { scope ->
            val label =
                when (scope) {
                    SearchScope.SONGS -> stringResource(R.string.scope_songs)
                    SearchScope.ALBUMS -> stringResource(R.string.scope_albums)
                    SearchScope.PLAYLISTS -> stringResource(R.string.scope_playlists)
                    SearchScope.ARTISTS -> stringResource(R.string.scope_artists)
                }
            FilterChip(
                selected = scope == selected,
                onClick = { onSelect(scope) },
                label = { Text(label) },
            )
        }
    }
}
