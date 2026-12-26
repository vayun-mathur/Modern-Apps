package com.vayunmathur.games.logicgate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.logicgate.R
import com.vayunmathur.games.logicgate.platform.ComponentCard
import com.vayunmathur.games.logicgate.platform.SandboxUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExtendedFloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.game.GameTopBarActions

/** The player's components under their group names, with a button to start a new one. */
@Composable
fun SandboxScreen(
    state: SandboxUiState,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    onOpenGameCenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppScaffold(
        title = stringResource(R.string.lg_sandbox_title),
        modifier = modifier,
        actions = { GameTopBarActions(onOpenGameCenter = onOpenGameCenter) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onCreate) {
                IconAdd(Modifier.clearAndSetSemantics {})
                Spacer(Modifier.width(Spacing.md))
                Text(stringResource(R.string.lg_new_component))
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(maxWidth = SANDBOX_GRID_MAX_WIDTH) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(COMPONENT_CARD_MIN_WIDTH),
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = Spacing.lg,
                        end = Spacing.lg,
                        top = padding.calculateTopPadding() + Spacing.sm,
                        bottom = padding.calculateBottomPadding() + FAB_CLEARANCE,
                    ),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.lg_sandbox_tagline), style = MaterialTheme.typography.titleMedium)
                }
                if (state.components.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            stringResource(R.string.lg_sandbox_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = Spacing.lg),
                        )
                    }
                }
                for ((group, cards) in state.groups) {
                    item(key = "group:$group", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            group,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = Spacing.lg).semantics { heading() },
                        )
                    }
                    items(cards, key = { it.id }) { card -> ComponentRow(card, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun ComponentRow(
    card: ComponentCard,
    onOpen: (String) -> Unit,
) {
    Card(onClick = { onOpen(card.id) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.md)) {
            Text(
                card.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                card.cost?.let {
                    pluralStringResource(
                        R.plurals.lg_component_summary,
                        card.outputs,
                        card.inputs,
                        card.outputs,
                        it,
                    )
                }
                    ?: pluralStringResource(R.plurals.lg_component_broken, card.outputs, card.inputs, card.outputs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val FAB_CLEARANCE = Spacing.xl * 4
private val COMPONENT_CARD_MIN_WIDTH = 260.dp
private val SANDBOX_GRID_MAX_WIDTH = 1080.dp
