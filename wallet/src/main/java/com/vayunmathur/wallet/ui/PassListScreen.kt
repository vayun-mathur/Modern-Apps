package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassQueryItem
import com.vayunmathur.wallet.domain.filterAndOrderPasses
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState

private val WIDE_GRID_BREAKPOINT = 600.dp
private val GRID_MIN_CARD_WIDTH = 280.dp
private val FAB_BOTTOM_CLEARANCE = 88.dp
private const val SECTION_PINNED = "__PINNED__"

/** Backward-compatible overload for direct pass-list callers and tests. */
@Composable
fun PassListScreen(
    passes: List<Pass>,
    decodeFields: (String) -> List<PassField>,
    onImport: () -> Unit,
    onPassClick: (Pass) -> Unit,
    selectedPassId: String? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    PassListScreen(
        state = PassListUiState(passes = passes, selectedPassId = selectedPassId, nowMs = nowMs),
        actions = PassListActions(decodeFields = decodeFields, onImport = onImport, onPassClick = onPassClick),
    )
}

/** Stored passes with search, category filter chips, hide-expired toggle, pinning, and countdowns. */
@Composable
fun PassListScreen(
    state: PassListUiState,
    actions: PassListActions,
    initialSearchOpen: Boolean = false,
    initialFabExpanded: Boolean = false,
) {
    var searchOpen by rememberSaveable { mutableStateOf(initialSearchOpen || state.searchQuery.isNotEmpty()) }
    val searchOpenDesc = stringResource(R.string.wallet_search_open)
    val searchCloseDesc = stringResource(R.string.wallet_search_close)
    val searchHint = stringResource(R.string.wallet_search_hint)

    val visiblePasses =
        remember(state.passes, state.searchQuery, state.activeFilter, state.hideExpired, state.nowMs) {
            val queryItems =
                state.passes.map { pass ->
                    val fields =
                        actions.decodeFields(pass.primaryFieldsJson) +
                            actions.decodeFields(pass.secondaryFieldsJson) +
                            actions.decodeFields(pass.auxiliaryFieldsJson) +
                            actions.decodeFields(pass.backFieldsJson)
                    val searchable =
                        buildString {
                            append(pass.logoText).append(' ')
                            append(pass.description).append(' ')
                            append(pass.organizationName).append(' ')
                            append(pass.serialNumber).append(' ')
                            append(pass.barcodeMessage).append(' ')
                            append(pass.notes).append(' ')
                            append(pass.balance).append(' ')
                            fields.forEach { append(it.label).append(' ').append(it.value).append(' ') }
                        }
                    PassQueryItem(pass, pass.kind, pass.isPinned, pass.relevantDate, pass.expirationDate, searchable)
                }
            filterAndOrderPasses(queryItems, state.searchQuery, state.activeFilter, state.hideExpired, state.nowMs)
        }

    AppScaffold(
        title = stringResource(R.string.app_name),
        search =
            if (searchOpen) {
                ScaffoldSearch(
                    query = state.searchQuery,
                    onQueryChange = actions.onSearchQueryChange,
                    placeholder = searchHint,
                )
            } else {
                null
            },
        actions = {
            if (state.passes.isNotEmpty()) {
                if (searchOpen) {
                    IconButton(
                        onClick = {
                            actions.onSearchQueryChange("")
                            searchOpen = false
                        },
                        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = searchCloseDesc },
                    ) { IconClose() }
                } else {
                    IconButton(
                        onClick = { searchOpen = true },
                        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = searchOpenDesc },
                    ) { IconSearch() }
                }
            }
        },
        floatingActionButton = {
            AddPassFabMenu(
                onScanBarcode = actions.onScanBarcode,
                onAddLoyaltyCard = actions.onAddLoyaltyCard,
                onImportPkPass = actions.onImport,
                initialExpanded = initialFabExpanded,
            )
        },
    ) { padding ->
        if (state.passes.isEmpty()) {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.padding(paneContentMargin())) {
                    Text(stringResource(R.string.pass_list_empty), textAlign = TextAlign.Start)
                }
            }
        } else {
            val margin = paneContentMargin()
            val sections = remember(visiblePasses) { buildPassSections(visiblePasses) }
            Column(Modifier.fillMaxSize().padding(padding)) {
                PassFilterBar(
                    activeFilter = state.activeFilter,
                    hideExpired = state.hideExpired,
                    horizontalPadding = margin,
                    onFilterChange = actions.onFilterChange,
                    onHideExpiredChange = actions.onHideExpiredChange,
                )
                if (visiblePasses.isEmpty()) {
                    EmptyFilterBody(onClearFilters = actions.onClearFilters)
                } else {
                    PassListBody(sections = sections, margin = margin, state = state, actions = actions)
                }
            }
        }
    }
}

private fun buildPassSections(passes: List<Pass>): Map<String, List<Pass>> {
    val result = LinkedHashMap<String, List<Pass>>()
    val pinned = passes.filter { it.isPinned }
    val regular = passes.filterNot { it.isPinned }
    if (pinned.isNotEmpty()) result[SECTION_PINNED] = pinned
    regular.groupBy { it.kind }.forEach { (kind, items) -> result[kind] = items }
    return result
}

@Composable
private fun EmptyFilterBody(onClearFilters: () -> Unit) {
    DesktopMaxWidthContainer(contentAlignment = Alignment.TopCenter) {
        Column(Modifier.padding(paneContentMargin()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.pass_list_no_matches))
            OutlinedButton(onClick = onClearFilters) { Text(stringResource(R.string.pass_clear_filters)) }
        }
    }
}

@Composable
private fun PassListBody(
    sections: Map<String, List<Pass>>,
    margin: Dp,
    state: PassListUiState,
    actions: PassListActions,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= WIDE_GRID_BREAKPOINT) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(GRID_MIN_CARD_WIDTH),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = FAB_BOTTOM_CLEARANCE),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { (key, group) ->
                    item(key = "header-$key", span = { GridItemSpan(maxLineSpan) }) { PassCategoryHeader(key) }
                    items(group, key = { it.id }) { pass -> PassCard(pass = pass, state = state, actions = actions) }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = FAB_BOTTOM_CLEARANCE),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { (key, group) ->
                    item(key = "header-$key") { PassCategoryHeader(key) }
                    items(group, key = { it.id }) { pass -> PassCard(pass = pass, state = state, actions = actions) }
                }
            }
        }
    }
}

@Composable
private fun PassCategoryHeader(sectionKey: String) {
    val label =
        when (sectionKey) {
            SECTION_PINNED -> stringResource(R.string.pass_section_pinned)
            "BOARDING_PASS" -> stringResource(R.string.pass_kind_boarding)
            "EVENT_TICKET" -> stringResource(R.string.pass_kind_event)
            "COUPON" -> stringResource(R.string.pass_kind_coupon)
            "STORE_CARD" -> stringResource(R.string.pass_kind_store)
            else -> stringResource(R.string.pass_kind_generic)
        }
    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}
