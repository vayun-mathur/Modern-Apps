package com.vayunmathur.books.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.BookSearchHit
import com.vayunmathur.books.platform.BookSearchUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text

/** Full-text in-book EPUB search screen jumping directly to any matched chapter and paragraph. */
@Composable
fun EpubSearchScreen(
    state: BookSearchUiState,
    onQueryChange: (String) -> Unit,
    onSelectHit: (BookSearchHit) -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.search_prompt_title),
        onNavigateBack = onBack,
        isRefreshing = state.isSearching,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = state.query,
                onQueryChange = onQueryChange,
                placeholder = stringResource(R.string.search_hint),
            ),
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            when {
                state.query.isBlank() ->
                    EmptyState(
                        title = stringResource(R.string.search_prompt_title),
                        message = stringResource(R.string.search_prompt_message),
                        icon = { IconSearch() },
                    )
                !state.isSearching && state.hits.isEmpty() ->
                    EmptyState(
                        title = stringResource(R.string.search_no_results_title),
                        message = stringResource(R.string.empty_filter_message),
                    )
                else ->
                    SearchResultsList(
                        hits = state.hits,
                        onSelectHit = onSelectHit,
                    )
            }
        }
    }
}

@Composable
private fun SearchResultsList(
    hits: List<BookSearchHit>,
    onSelectHit: (BookSearchHit) -> Unit,
) {
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "match_count") {
            Text(
                text = pluralStringResource(R.plurals.search_match_count, hits.size, hits.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        itemsIndexed(
            items = hits,
            key = { index, hit -> "${hit.chapterIndex}:${hit.paragraphIndex}:$index" },
        ) { _, hit ->
            val annotated =
                buildAnnotatedString {
                    val safeStart = hit.matchStart.coerceIn(0, hit.snippet.length)
                    val safeEnd = hit.matchEnd.coerceIn(safeStart, hit.snippet.length)
                    append(hit.snippet.substring(0, safeStart))
                    withStyle(
                        SpanStyle(
                            background = highlightBg,
                            color = highlightFg,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    ) {
                        append(hit.snippet.substring(safeStart, safeEnd))
                    }
                    append(hit.snippet.substring(safeEnd))
                }
            ElevatedCard(
                onClick = { onSelectHit(hit) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = hit.chapterTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
