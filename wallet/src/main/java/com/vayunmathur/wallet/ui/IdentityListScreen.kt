package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.domain.IdentityCategory
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityQueryItem
import com.vayunmathur.wallet.domain.IdentityRules
import com.vayunmathur.wallet.platform.IdentityListActions
import com.vayunmathur.wallet.platform.IdentityListUiState
import java.time.Instant
import java.time.ZoneOffset

private val WIDE_GRID_BREAKPOINT = 600.dp
private val GRID_MIN_CARD_WIDTH = 280.dp
private val FAB_BOTTOM_CLEARANCE = 88.dp
private const val SECTION_PINNED = "__PINNED__"

/** Tab 3 — Biometric-gated Identity documents screen with category filters and masked previews. */
@Composable
fun IdentityListScreen(
    state: IdentityListUiState,
    actions: IdentityListActions,
) {
    val locked = state.lockEnabled && state.deviceCanAuthenticate && !state.isUnlocked
    var searchOpen by rememberSaveable { mutableStateOf(state.searchQuery.isNotEmpty()) }
    val searchOpenDesc = stringResource(R.string.identity_search_open)
    val searchCloseDesc = stringResource(R.string.wallet_search_close)
    val searchHint = stringResource(R.string.wallet_search_hint)
    val lockNowLabel = stringResource(R.string.identity_lock_now)

    val today = remember(state.nowMs) { Instant.ofEpochMilli(state.nowMs).atOffset(ZoneOffset.UTC).toLocalDate() }
    val visibleDocs =
        remember(state.documents, state.searchQuery, state.activeCategory, today) {
            val items =
                state.documents.map { doc ->
                    val type = IdentityDocumentType.fromStorage(doc.type)
                    val fields = IdentityCodec.decode(doc.fieldsJson)
                    val expiry = fields?.let(IdentityRules::expiryDateOf).orEmpty()
                    val searchable =
                        if (fields != null) {
                            IdentityRules.searchableText(fields, doc.notes)
                        } else {
                            "${doc.title} ${doc.subtitle} ${doc.notes}"
                        }
                    IdentityQueryItem(doc, type, doc.isPinned, expiry, searchable)
                }
            IdentityRules.filterAndOrder(items, state.searchQuery, state.activeCategory, today)
        }

    AppScaffold(
        title = stringResource(R.string.tab_identity),
        search =
            if (!locked && searchOpen) {
                ScaffoldSearch(
                    query = state.searchQuery,
                    onQueryChange = actions.onSearchQueryChange,
                    placeholder = searchHint,
                )
            } else {
                null
            },
        actions = {
            if (!locked && state.documents.isNotEmpty()) {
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
            if (!locked && state.lockEnabled && state.deviceCanAuthenticate) {
                IconButton(
                    onClick = actions.onLockNow,
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = lockNowLabel },
                ) { IconLock() }
            }
            if (!locked) {
                OverflowMenu(icon = { IconMoreVert() }) {
                    Item(
                        text =
                            if (state.lockEnabled) {
                                stringResource(R.string.identity_lock_setting_on)
                            } else {
                                stringResource(R.string.identity_lock_setting_off)
                            },
                        leadingIcon = { IconLock() },
                        onClick = { actions.onToggleLockPreference(!state.lockEnabled) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (!locked) {
                FloatingActionButton(onClick = actions.onAddDocument) { IconAdd() }
            }
        },
    ) { padding ->
        if (locked) {
            IdentityLockGate(onUnlockClick = actions.onUnlockClick, modifier = Modifier.padding(padding))
        } else if (state.documents.isEmpty()) {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.padding(paneContentMargin())) {
                    Text(stringResource(R.string.identity_list_empty), textAlign = TextAlign.Start)
                }
            }
        } else {
            val margin = paneContentMargin()
            val sections = remember(visibleDocs) { buildIdentitySections(visibleDocs) }
            Column(Modifier.fillMaxSize().padding(padding)) {
                IdentityFilterBar(
                    activeCategory = state.activeCategory,
                    horizontalPadding = margin,
                    onCategoryChange = actions.onCategoryChange,
                )
                if (visibleDocs.isEmpty()) {
                    EmptyIdentityFilterBody(onClearFilters = actions.onClearFilters)
                } else {
                    IdentityListBody(sections = sections, margin = margin, state = state, actions = actions)
                }
            }
        }
    }
}

@Composable
private fun IdentityFilterBar(
    activeCategory: IdentityCategory,
    horizontalPadding: Dp,
    onCategoryChange: (IdentityCategory) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(IdentityCategory.entries, key = { it.name }) { category ->
            val selected = category == activeCategory
            FilterChip(
                selected = selected,
                onClick = { onCategoryChange(category) },
                leadingIcon = if (selected) ({ IconCheck() }) else null,
                label = { Text(stringResource(IdentityTypeLabels.categoryRes(category))) },
            )
        }
    }
}

private fun buildIdentitySections(documents: List<IdentityDocument>): Map<String, List<IdentityDocument>> {
    val result = LinkedHashMap<String, List<IdentityDocument>>()
    val pinned = documents.filter { it.isPinned }
    val regular = documents.filterNot { it.isPinned }
    if (pinned.isNotEmpty()) result[SECTION_PINNED] = pinned
    regular
        .groupBy { IdentityDocumentType.fromStorage(it.type).category.name }
        .forEach { (cat, items) -> result[cat] = items }
    return result
}

@Composable
private fun EmptyIdentityFilterBody(onClearFilters: () -> Unit) {
    DesktopMaxWidthContainer(contentAlignment = Alignment.TopCenter) {
        Column(Modifier.padding(paneContentMargin()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.identity_list_no_matches))
            OutlinedButton(onClick = onClearFilters) { Text(stringResource(R.string.pass_clear_filters)) }
        }
    }
}

@Composable
private fun IdentityListBody(
    sections: Map<String, List<IdentityDocument>>,
    margin: Dp,
    state: IdentityListUiState,
    actions: IdentityListActions,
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
                    item(key = "header-$key", span = { GridItemSpan(maxLineSpan) }) { IdentitySectionHeader(key) }
                    items(group, key = { it.id }) { doc ->
                        IdentityCard(
                            document = doc,
                            isSelected = doc.id == state.selectedDocumentId,
                            nowMs = state.nowMs,
                            onClick = { actions.onDocumentClick(doc) },
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = FAB_BOTTOM_CLEARANCE),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { (key, group) ->
                    item(key = "header-$key") { IdentitySectionHeader(key) }
                    items(group, key = { it.id }) { doc ->
                        IdentityCard(
                            document = doc,
                            isSelected = doc.id == state.selectedDocumentId,
                            nowMs = state.nowMs,
                            onClick = { actions.onDocumentClick(doc) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IdentitySectionHeader(sectionKey: String) {
    val label =
        if (sectionKey == SECTION_PINNED) {
            stringResource(R.string.pass_section_pinned)
        } else {
            val cat = IdentityCategory.entries.firstOrNull { it.name == sectionKey } ?: IdentityCategory.ALL
            stringResource(IdentityTypeLabels.categoryRes(cat))
        }
    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}
