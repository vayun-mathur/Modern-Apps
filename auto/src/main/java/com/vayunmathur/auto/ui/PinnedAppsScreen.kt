package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.auto.R
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.domain.PinnedAppRow
import com.vayunmathur.auto.domain.PinnedAppsViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.library.ui.rememberMessenger

/**
 * The phone pin picker: every discovered car app with a check plus up/down
 * reorder. Pins cap at [PinnedAppsPrefs.MAX_PINNED]; overflow reports on the
 * shared snackbar host — never a Toast.
 */
@Composable
@androidx.car.app.annotations.ExperimentalCarApi
fun PinnedAppsScreen(
    onNavigateBack: () -> Unit,
    viewModel: PinnedAppsViewModel = viewModel(),
) {
    val messenger = rememberMessenger()
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val rejected by viewModel.rejected.collectAsStateWithLifecycle()
    val pluralFullMessage =
        pluralStringResource(
            R.plurals.pinned_apps_full,
            PinnedAppsPrefs.MAX_PINNED,
            PinnedAppsPrefs.MAX_PINNED,
        )
    LaunchedEffect(rejected) {
        if (rejected != null) {
            messenger.show(pluralFullMessage)
            viewModel.consumeRejected()
        }
    }
    PinnedAppsScreen(
        onNavigateBack = onNavigateBack,
        rows = rows,
        onToggle = { viewModel.toggle(it) },
        onMoveUp = { viewModel.moveUp(it) },
        onMoveDown = { viewModel.moveDown(it) },
        hasLoaded = hasLoaded,
    )
}

/**
 * Stateless pin picker: every row with a check plus up/down reorder. Constrained
 * with [DesktopMaxWidthContainer] on wide screens so checkboxes and reorder
 * controls stay paired at a readable measure.
 */
@Composable
@androidx.car.app.annotations.ExperimentalCarApi
fun PinnedAppsScreen(
    onNavigateBack: () -> Unit,
    rows: List<PinnedAppRow>,
    onToggle: (String) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    hasLoaded: Boolean = true,
) {
    val scrollBehavior = appBarScrollBehavior()
    val pinnedCount = rows.count { it.rank != null }
    AppScaffold(
        title = stringResource(R.string.pinned_apps_title),
        onNavigateBack = onNavigateBack,
        scrollBehavior = scrollBehavior,
        isRefreshing = !hasLoaded,
        refreshEnabled = false,
    ) { padding ->
        if (!hasLoaded) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@AppScaffold
        }
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (rows.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.car_no_apps),
                    icon = { IconApps() },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        Text(
                            text =
                                pluralStringResource(
                                    R.plurals.pinned_apps_body,
                                    PinnedAppsPrefs.MAX_PINNED,
                                    PinnedAppsPrefs.MAX_PINNED,
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    items(rows, key = { it.app.id }) { row ->
                        PinnedAppRowCard(
                            row = row,
                            canMoveUp = row.rank != null && row.rank > 0,
                            canMoveDown = row.rank != null && row.rank < pinnedCount - 1,
                            onToggle = { onToggle(row.app.id) },
                            onMoveUp = { onMoveUp(row.app.id) },
                            onMoveDown = { onMoveDown(row.app.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedAppRowCard(
    row: PinnedAppRow,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val appLabel = row.app.label.toString()
    val isPinned = row.rank != null
    val moveUpDescription = stringResource(R.string.pinned_apps_move_up, appLabel)
    val moveDownDescription = stringResource(R.string.pinned_apps_move_down, appLabel)
    Card(Modifier.fillMaxWidth()) {
        ListItem(
            modifier =
                Modifier.toggleable(
                    value = isPinned,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                ),
            headlineContent = {
                Text(
                    appLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent =
                row.rank?.let { rank ->
                    {
                        Text(
                            stringResource(R.string.pinned_apps_rank, rank + 1),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            leadingContent = {
                Checkbox(checked = isPinned, onCheckedChange = null)
            },
            trailingContent = {
                if (isPinned) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onMoveUp,
                            enabled = canMoveUp,
                            modifier = Modifier.semantics { contentDescription = moveUpDescription },
                        ) {
                            IconKeyboardArrowUp(Modifier.clearAndSetSemantics {})
                        }
                        IconButton(
                            onClick = onMoveDown,
                            enabled = canMoveDown,
                            modifier = Modifier.semantics { contentDescription = moveDownDescription },
                        ) {
                            IconKeyboardArrowDown(Modifier.clearAndSetSemantics {})
                        }
                    }
                }
            },
        )
    }
}
