package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.PagerTab
import com.vayunmathur.library.ui.TabStyle
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.web.R
import com.vayunmathur.web.data.WebSearchKind
import com.vayunmathur.web.data.WebSearchRepository
import com.vayunmathur.web.data.WebSearchResponse
import com.vayunmathur.web.platform.ContentFilters
import com.vayunmathur.web.platform.SearchEngine
import kotlinx.coroutines.launch

/**
 * Native search results page for the self-hosted engine ([SearchEngine.SELF_HOSTED]).
 *
 * Calls the JSON API and renders results with on-device Compose UI — no WebView,
 * no engine HTML. Shown by [BrowserContent] when the active tab holds a
 * `search://` pseudo-URL (see [nativeSearchUrl]).
 *
 * Query logging decision: the query itself is NOT written to history — only
 * result taps the user opens are recorded (via [onOpenResult]). A search box
 * is not a visit, and logging every keystroke-confirmed query would pollute
 * history with non-pages.
 */
/**
 * Text, images and news as three swipeable peer pages for one query. Each
 * page owns its fetch state, so swiping (or tapping) never flashes another
 * kind's results and the old shared-slot tab-switch race is gone by
 * construction. Explicit page->kind order below (never
 * `WebSearchKind.entries[page]`: a future enum reorder must not silently
 * mismatch pages).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchResultsPage(
    query: String,
    onOpenResult: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    TabbedPagerScaffold(
        modifier = modifier,
        tabStyle = TabStyle.PrimaryTabRow,
        topBar = { TopAppBar(title = { Text(query) }) },
        tabs = listOf(
            PagerTab(stringResource(R.string.search_tab_text)) {
                DesktopMaxWidthContainer {
                    SearchKindResults(query, WebSearchKind.TEXT, onOpenResult)
                }
            },
            PagerTab(stringResource(R.string.search_tab_images)) {
                DesktopMaxWidthContainer {
                    // SearchImageResults owns its own paginated fetch (the grid needs
                    // append semantics the shared response does not have).
                    SearchImageResults(query = query, onOpenResult = onOpenResult)
                }
            },
            PagerTab(stringResource(R.string.search_tab_news)) {
                DesktopMaxWidthContainer {
                    SearchKindResults(query, WebSearchKind.NEWS, onOpenResult)
                }
            },
        ),
    )
}

/** One text-like result kind (TEXT or NEWS) with its own fetch state. */
@Composable
private fun SearchKindResults(
    query: String,
    kind: WebSearchKind,
    onOpenResult: (String) -> Unit,
) {
    val context = LocalContext.current
    val searchFailedText = stringResource(R.string.search_failed)
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    var response by remember(query, kind) { mutableStateOf<WebSearchResponse?>(null) }
    var loading by remember(query, kind) { mutableStateOf(true) }
    var failure by remember(query, kind) { mutableStateOf<String?>(null) }
    var page by remember(query, kind) { mutableIntStateOf(1) }

    fun load(requestedPage: Int) {
        loading = true
        failure = null
        scope.launch {
            runCatching {
                WebSearchRepository.search(
                    query = query,
                    kind = kind,
                    safeSearch = ContentFilters.filterSearchResults(context),
                    page = requestedPage,
                )
            }.onSuccess {
                response = if (requestedPage > 1 && response?.query == it.query) {
                    appendPage(response, it)
                } else {
                    it
                }
                page = requestedPage
                loading = false
            }.onFailure { e ->
                failure = context.friendlyError(e)
                loading = false
                messenger.show(searchFailedText)
            }
        }
    }

    LaunchedEffect(query, kind) { load(1) }

    Box(Modifier.fillMaxSize()) {
        when {
            loading && response == null -> Box(Modifier.fillMaxSize())

            failure != null && response == null -> SearchErrorState(
                message = failure.orEmpty(),
                onRetry = { load(1) },
            )

            else -> {
                val resp = response
                // Degraded server reply: lists are empty and an
                // upstream error is set.
                if (resp?.error != null && resp.text.isNullOrEmpty() &&
                    resp.images.isNullOrEmpty() && resp.news.isNullOrEmpty()
                ) {
                    SearchErrorState(
                        message = resp.error.orEmpty(),
                        onRetry = { load(1) },
                    )
                } else when (kind) {
                    WebSearchKind.TEXT -> SearchTextResults(
                        items = resp?.text.orEmpty(),
                        loadingMore = loading,
                        onOpenResult = onOpenResult,
                        onLoadMore = { load(page + 1) },
                    )
                    WebSearchKind.NEWS -> SearchNewsResults(
                        items = resp?.news.orEmpty(),
                        onOpenResult = onOpenResult,
                    )
                    WebSearchKind.IMAGES -> Box(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun SearchErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyState(title = stringResource(R.string.search_failed))
        if (message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

/** Appends page 2+ results onto the accumulated [previous] response. */
private fun appendPage(
    previous: WebSearchResponse?,
    next: WebSearchResponse,
): WebSearchResponse {
    if (previous == null) return next
    return previous.copy(
        text = (previous.text.orEmpty() + next.text.orEmpty()).ifEmpty { null },
        news = (previous.news.orEmpty() + next.news.orEmpty()).ifEmpty { null },
        // Images paginate inside SearchImageResults, which owns its own accumulation.
        error = next.error,
    )
}
