package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.web.R
import com.vayunmathur.web.Route
import com.vayunmathur.web.data.WebSearchKind
import com.vayunmathur.web.data.WebSearchRepository
import com.vayunmathur.web.data.WebSearchResponse
import com.vayunmathur.web.platform.ContentFilters
import com.vayunmathur.web.platform.SearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Native search results page for the self-hosted engine ([SearchEngine.SELF_HOSTED]).
 *
 * Calls the JSON API and renders results with on-device Compose UI — no WebView,
 * no engine HTML. Shown by [BrowserContent] when the active tab holds a
 * `search://` pseudo-URL (see `nativeSearchUrl`).
 *
 * Query logging decision: the query itself is NOT written to history — only
 * result taps the user opens are recorded (via [onOpenResult]).
 */
/**
 * Text, images and news as three sibling **routes** ([Route.SearchText],
 * [Route.SearchImages], [Route.SearchNews]) for one query, hosted by a
 * nested [MainNavigation] under the Browser tab — the tab stays the
 * group's parent, so Back returns to browsing and the browser chrome
 * (which owns the bottom/top bars outside this host) never moves. A
 * swipe or tab tap replaces the sibling on the nested stack via
 * [SwipeRouteHost]; it never pushes, so the three kinds cannot pile up.
 *
 * Each kind owns its fetch state in a per-kind slot of the remembered
 * [SearchKindStates] holder, keyed by query and kind: switching routes
 * uncomposes a kind without losing its response, scroll is the route
 * entry's own, and the old shared-slot tab-switch race (a slow Text
 * reply overwriting News) is gone by construction — a reply only ever
 * writes its own kind's slot. Explicit route<->kind mapping below
 * (never enum order): a future enum reorder must not mismatch routes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchResultsPage(
    query: String,
    onOpenResult: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialKind: WebSearchKind = WebSearchKind.TEXT,
) {
    var savedKindName by rememberSaveable(query) { mutableStateOf(initialKind.name) }
    val restoredKind = WebSearchKind.entries.firstOrNull { it.name == savedKindName } ?: initialKind
    val backStack = remember(query) {
        NavBackStack(arrayOf(searchRouteFor(query, restoredKind)))
    }
    LaunchedEffect(backStack.backStack.lastOrNull()) {
        val current = when (backStack.backStack.lastOrNull()) {
            is Route.SearchImages -> WebSearchKind.IMAGES
            is Route.SearchNews -> WebSearchKind.NEWS
            else -> WebSearchKind.TEXT
        }
        savedKindName = current.name
    }
    val states = remember(query) { SearchKindStates() }
    SearchResultsShell(query = query, backStack = backStack, modifier = modifier) {
        MainNavigation(backStack = backStack) {
            entry<Route.SearchText>(metadata = SiblingPage()) {
                DesktopMaxWidthContainer {
                    SearchKindResults(query, WebSearchKind.TEXT, states.text, onOpenResult)
                }
            }
            entry<Route.SearchImages>(metadata = SiblingPage()) {
                DesktopMaxWidthContainer(maxWidth = 1120.dp) {
                    // SearchImageResults owns its own paginated fetch (the grid needs
                    // append semantics the shared response does not have).
                    SearchImageResults(query = query, onOpenResult = onOpenResult)
                }
            }
            entry<Route.SearchNews>(metadata = SiblingPage()) {
                DesktopMaxWidthContainer {
                    SearchKindResults(query, WebSearchKind.NEWS, states.news, onOpenResult)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchResultsShell(
    query: String,
    backStack: NavBackStack<Route>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    SwipeRouteHost(
        backStack = backStack,
        tabs = listOf(
            RouteTab(Route.SearchText(query), stringResource(R.string.search_tab_text)),
            RouteTab(Route.SearchImages(query), stringResource(R.string.search_tab_images)),
            RouteTab(Route.SearchNews(query), stringResource(R.string.search_tab_news)),
        ),
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(query, maxLines = 1, overflow = TextOverflow.Ellipsis) }) },
        content = { content() },
    )
}

/** The sibling route for [kind] over [query] — the deep-link resolution for search. */
internal fun searchRouteFor(query: String, kind: WebSearchKind): Route = when (kind) {
    WebSearchKind.TEXT -> Route.SearchText(query)
    WebSearchKind.IMAGES -> Route.SearchImages(query)
    WebSearchKind.NEWS -> Route.SearchNews(query)
}

/** Per-kind fetch slots for one query, surviving sibling route switches. */
internal class SearchKindStates {
    val text = SearchKindState()
    val news = SearchKindState()
}

internal class SearchKindState {
    var response: WebSearchResponse? by mutableStateOf(null)
    var loading: Boolean by mutableStateOf(true)
    var failure: String? by mutableStateOf(null)
    var page: Int by mutableIntStateOf(1)
}

/** One text-like result kind (TEXT or NEWS) with its own fetch state in [state]. */
@Composable
private fun SearchKindResults(
    query: String,
    kind: WebSearchKind,
    state: SearchKindState,
    onOpenResult: (String) -> Unit,
) {
    val context = LocalContext.current
    val searchFailedText = stringResource(R.string.search_failed)
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()

    fun load(requestedPage: Int) {
        state.loading = true
        state.failure = null
        scope.launch {
            runCatching {
                val safeSearch = withContext(Dispatchers.IO) {
                    ContentFilters.filterSearchResults(context)
                }
                val res = WebSearchRepository.search(
                    query = query,
                    kind = kind,
                    safeSearch = safeSearch,
                    page = requestedPage,
                )
                state.response = if (requestedPage > 1 && state.response?.query == res.query) {
                    appendPage(state.response, res)
                } else {
                    res
                }
                state.page = requestedPage
                state.loading = false
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.status("SearchResultsPage", "search failed for $kind", e)
                state.failure = context.friendlyError(e)
                state.loading = false
                messenger.show(searchFailedText)
            }
        }
    }

    LaunchedEffect(query, kind) { if (state.response == null && state.failure == null) load(1) }

    Box(Modifier.fillMaxSize()) {
        when {
            state.loading && state.response == null -> Box(Modifier.fillMaxSize())

            state.failure != null && state.response == null -> SearchErrorState(
                message = state.failure.orEmpty(),
                onRetry = { load(1) },
            )

            else -> {
                val resp = state.response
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
                        loadingMore = state.loading,
                        onOpenResult = onOpenResult,
                        onLoadMore = { load(state.page + 1) },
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
internal fun SearchErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    ErrorState(
        title = stringResource(R.string.search_failed),
        message = message.takeIf { it.isNotBlank() },
        retryLabel = stringResource(R.string.retry),
        onRetry = onRetry,
    )
}

/** Appends page 2+ results onto the accumulated [previous] response, dropping duplicates. */
internal fun appendPage(
    previous: WebSearchResponse?,
    next: WebSearchResponse,
): WebSearchResponse {
    if (previous == null) return next
    return previous.copy(
        text = (previous.text.orEmpty() + next.text.orEmpty())
            .distinctBy { it.url to it.title }
            .ifEmpty { null },
        news = (previous.news.orEmpty() + next.news.orEmpty())
            .distinctBy { it.url to it.title }
            .ifEmpty { null },
        error = next.error,
    )
}
