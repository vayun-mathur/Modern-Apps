package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.platform.SearchActions
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.R as UiR

/**
 * The catalog search screen, with no dependency on the ViewModel so it can be rendered
 * from a `@Preview` — see `src/screenshotTest`, which is where the store listing images
 * come from.
 *
 * Screen-level search goes through the scaffold: [AppScaffold]'s `search` slot
 * renders the field as the top app bar's title, and the bar's own navigation
 * icon (wired to [backStack]) closes the page — no standalone search bar and
 * no floating overlay bar.
 */
@Composable
fun SearchScreen(
    backStack: NavBackStack<Route>,
    actions: SearchActions,
    /**
     * Seed for the screen's own UI-only state (what is typed in the box). The app always
     * takes the default; a preview sets it to capture a screen with results on it.
     */
    initialQuery: String = "",
    /** Flips true once the catalog finishes loading so an open search refreshes automatically. */
    catalogReady: Boolean = true,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val results = remember(query, actions, catalogReady) { actions.search(query) }
    val viewDetailsLabel = stringResource(R.string.view_details)

    AppScaffold(
        title = stringResource(UiR.string.search),
        backStack = backStack,
        search =
            ScaffoldSearch(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(UiR.string.search),
            ),
    ) { padding ->
        // Letterbox the single results column on expanded windows.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            if (query.isNotBlank() && results.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.no_search_results),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(results, key = { it.id }) { r ->
                        val isNavigable = !r.id.startsWith("CONST_")
                        ListItem(
                            headlineContent = {
                                Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(r.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = if (isNavigable) ({ IconChevronRight() }) else null,
                            modifier =
                                if (isNavigable) {
                                    Modifier.clickable(onClickLabel = viewDetailsLabel) {
                                        actions.selectObject(r.id)
                                        // Drop the search page from the stack so back from the
                                        // detail page returns straight to the sky map.
                                        backStack.pop()
                                        backStack.add(Route.ObjectDetail(r.id))
                                    }
                                } else {
                                    Modifier
                                },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
