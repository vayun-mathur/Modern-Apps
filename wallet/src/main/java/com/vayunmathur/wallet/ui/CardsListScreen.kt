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
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.CardFilter
import com.vayunmathur.wallet.domain.WalletTabClassifier
import com.vayunmathur.wallet.platform.CardsListActions
import com.vayunmathur.wallet.platform.CardsListUiState
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState
import java.util.Locale

private val WIDE_GRID_BREAKPOINT = 600.dp
private val GRID_MIN_CARD_WIDTH = 280.dp
private val FAB_BOTTOM_CLEARANCE = 88.dp
private const val SECTION_PINNED = "__PINNED__"

/** Tab 2 — Everyday structured Cards (Loyalty & Rewards, Gift Cards, Memberships & Clubs). */
@Composable
fun CardsListScreen(
    state: CardsListUiState,
    actions: CardsListActions,
    initialFabExpanded: Boolean = false,
) {
    var searchOpen by rememberSaveable { mutableStateOf(state.searchQuery.isNotEmpty()) }
    val searchOpenDesc = stringResource(R.string.cards_search_open)
    val searchCloseDesc = stringResource(R.string.wallet_search_close)
    val searchHint = stringResource(R.string.wallet_search_hint)

    val visibleCards =
        remember(state.cards, state.searchQuery, state.activeFilter) {
            filterCards(state.cards, state.searchQuery, state.activeFilter)
        }
    val cardPassState =
        remember(state.cards, state.selectedPassId, state.nowMs) {
            PassListUiState(passes = state.cards, selectedPassId = state.selectedPassId, nowMs = state.nowMs)
        }
    val cardPassActions =
        remember(actions) {
            PassListActions(decodeFields = actions.decodeFields, onImport = {}, onPassClick = actions.onCardClick)
        }

    AppScaffold(
        title = stringResource(R.string.tab_cards),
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
            if (state.cards.isNotEmpty()) {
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
            AddCardFabMenu(
                onScanBarcode = actions.onScanBarcode,
                onAddCard = actions.onAddCard,
                initialExpanded = initialFabExpanded,
            )
        },
    ) { padding ->
        if (state.cards.isEmpty()) {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.padding(paneContentMargin())) {
                    Text(stringResource(R.string.cards_list_empty), textAlign = TextAlign.Start)
                }
            }
        } else {
            val margin = paneContentMargin()
            val sections = remember(visibleCards) { buildCardSections(visibleCards) }
            Column(Modifier.fillMaxSize().padding(padding)) {
                CardFilterBar(
                    activeFilter = state.activeFilter,
                    horizontalPadding = margin,
                    onFilterChange = actions.onFilterChange,
                )
                if (visibleCards.isEmpty()) {
                    EmptyCardsFilterBody(onClearFilters = actions.onClearFilters)
                } else {
                    CardsListBody(
                        sections = sections,
                        margin = margin,
                        state = cardPassState,
                        actions = cardPassActions,
                    )
                }
            }
        }
    }
}

private fun filterCards(
    cards: List<Pass>,
    query: String,
    filter: CardFilter,
): List<Pass> {
    val tokens =
        query
            .trim()
            .lowercase(Locale.US)
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
    return cards.filter { pass ->
        val category = WalletTabClassifier.resolveCardCategory(pass.cardCategory)
        val filterMatches =
            when (filter) {
                CardFilter.ALL -> true
                CardFilter.LOYALTY -> category == CardCategory.LOYALTY
                CardFilter.GIFT_CARD -> category == CardCategory.GIFT_CARD
                CardFilter.MEMBERSHIP -> category == CardCategory.MEMBERSHIP
            }
        if (!filterMatches) return@filter false
        if (tokens.isEmpty()) return@filter true
        val hay =
            listOf(
                pass.organizationName,
                pass.logoText,
                pass.description,
                pass.barcodeMessage,
                pass.balance,
                pass.membershipTier,
                pass.notes,
            ).joinToString(" ").lowercase(Locale.US)
        tokens.all { hay.contains(it) }
    }
}

private fun buildCardSections(cards: List<Pass>): Map<String, List<Pass>> {
    val result = LinkedHashMap<String, List<Pass>>()
    val pinned = cards.filter { it.isPinned }
    val regular = cards.filterNot { it.isPinned }
    if (pinned.isNotEmpty()) result[SECTION_PINNED] = pinned
    regular
        .groupBy { WalletTabClassifier.resolveCardCategory(it.cardCategory).name }
        .forEach { (cat, items) -> result[cat] = items }
    return result
}

@Composable
private fun EmptyCardsFilterBody(onClearFilters: () -> Unit) {
    DesktopMaxWidthContainer(contentAlignment = Alignment.TopCenter) {
        Column(Modifier.padding(paneContentMargin()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.cards_list_no_matches))
            OutlinedButton(onClick = onClearFilters) { Text(stringResource(R.string.pass_clear_filters)) }
        }
    }
}

@Composable
private fun CardsListBody(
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
                    item(key = "header-$key", span = { GridItemSpan(maxLineSpan) }) { CardSectionHeader(key) }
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
                    item(key = "header-$key") { CardSectionHeader(key) }
                    items(group, key = { it.id }) { pass -> PassCard(pass = pass, state = state, actions = actions) }
                }
            }
        }
    }
}

@Composable
private fun CardSectionHeader(sectionKey: String) {
    val label =
        when (sectionKey) {
            SECTION_PINNED -> stringResource(R.string.pass_section_pinned)
            CardCategory.GIFT_CARD.name -> stringResource(R.string.filter_gift_cards)
            CardCategory.MEMBERSHIP.name -> stringResource(R.string.filter_memberships)
            else -> stringResource(R.string.filter_loyalty)
        }
    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}
