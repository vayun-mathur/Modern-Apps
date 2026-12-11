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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.isExpired

private val WIDE_GRID_BREAKPOINT = 600.dp
private val GRID_MIN_CARD_WIDTH = 280.dp
private val FAB_BOTTOM_CLEARANCE = 88.dp

/** Stored passes, grouped by kind, upcoming relevant dates first. */
@Composable
fun PassListScreen(
    passes: List<Pass>,
    decodeFields: (String) -> List<PassField>,
    onImport: () -> Unit,
    onPassClick: (Pass) -> Unit,
    selectedPassId: String? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        floatingActionButton = {
            FloatingActionButton(onClick = onImport) { IconAdd() }
        },
    ) { padding ->
        if (passes.isEmpty()) {
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(Modifier.padding(paneContentMargin())) {
                    Text(
                        stringResource(R.string.pass_list_empty),
                        textAlign = TextAlign.Start,
                    )
                }
            }
        } else {
            val grouped = remember(passes) { passes.groupBy { it.kind } }
            val margin = paneContentMargin()
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                if (maxWidth >= WIDE_GRID_BREAKPOINT) {
                    PassListGrid(
                        grouped = grouped,
                        margin = margin,
                        nowMs = nowMs,
                        selectedPassId = selectedPassId,
                        decodeFields = decodeFields,
                        onPassClick = onPassClick,
                    )
                } else {
                    PassListColumn(
                        grouped = grouped,
                        margin = margin,
                        nowMs = nowMs,
                        selectedPassId = selectedPassId,
                        decodeFields = decodeFields,
                        onPassClick = onPassClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun PassListColumn(
    grouped: Map<String, List<Pass>>,
    margin: Dp,
    nowMs: Long,
    selectedPassId: String?,
    decodeFields: (String) -> List<PassField>,
    onPassClick: (Pass) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = 16.dp, bottom = FAB_BOTTOM_CLEARANCE),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        grouped.forEach { (kind, group) ->
            item(key = "header-$kind") {
                PassCategoryHeader(kind)
            }
            items(group, key = { it.id }) { pass ->
                PassCard(
                    pass = pass,
                    expired = isExpired(pass.expirationDate, nowMs),
                    isSelected = pass.id == selectedPassId,
                    decodeFields = decodeFields,
                    onClick = { onPassClick(pass) },
                )
            }
        }
    }
}

@Composable
private fun PassListGrid(
    grouped: Map<String, List<Pass>>,
    margin: Dp,
    nowMs: Long,
    selectedPassId: String?,
    decodeFields: (String) -> List<PassField>,
    onPassClick: (Pass) -> Unit,
) {
    LazyVerticalGrid(
        columns = adaptiveGridCells(GRID_MIN_CARD_WIDTH),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = 16.dp, bottom = FAB_BOTTOM_CLEARANCE),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        grouped.forEach { (kind, group) ->
            item(key = "header-$kind", span = { GridItemSpan(maxLineSpan) }) {
                PassCategoryHeader(kind)
            }
            items(group, key = { it.id }) { pass ->
                PassCard(
                    pass = pass,
                    expired = isExpired(pass.expirationDate, nowMs),
                    isSelected = pass.id == selectedPassId,
                    decodeFields = decodeFields,
                    onClick = { onPassClick(pass) },
                )
            }
        }
    }
}

@Composable
private fun PassCategoryHeader(kind: String) {
    Text(
        kindLabel(kind),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun PassCard(
    pass: Pass,
    expired: Boolean,
    isSelected: Boolean,
    decodeFields: (String) -> List<PassField>,
    onClick: () -> Unit,
) {
    val primary = remember(pass.id, pass.primaryFieldsJson) { decodeFields(pass.primaryFieldsJson) }
    val cardColors =
        if (isSelected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        }
    Card(
        onClick = onClick,
        colors = cardColors,
        modifier =
            Modifier
                .alpha(if (expired) 0.55f else 1f)
                .semantics { selected = isSelected },
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = {
                Text(pass.logoText.ifBlank { pass.description }.ifBlank { pass.organizationName })
            },
            supportingContent = {
                Column {
                    Text(pass.organizationName)
                    if (primary.isNotEmpty()) {
                        Text(
                            primary.joinToString(" · ") { field ->
                                listOf(
                                    field.label,
                                    field.value,
                                ).filter { it.isNotBlank() }.joinToString(": ")
                            },
                        )
                    }
                    if (expired) Text(stringResource(R.string.pass_expired))
                }
            },
        )
    }
}

@Composable
private fun kindLabel(kind: String): String =
    when (kind) {
        "BOARDING_PASS" -> stringResource(R.string.pass_kind_boarding)
        "EVENT_TICKET" -> stringResource(R.string.pass_kind_event)
        "COUPON" -> stringResource(R.string.pass_kind_coupon)
        "STORE_CARD" -> stringResource(R.string.pass_kind_store)
        else -> stringResource(R.string.pass_kind_generic)
    }
