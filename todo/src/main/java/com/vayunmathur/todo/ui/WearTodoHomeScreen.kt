package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.WearTodoStore

/**
 * Watch home = the phone app's drawer: smart views in phone order, then
 * lists, then tags, each with its open-task count, plus quick add. Rendered
 * from the cached catalog, so it works with the phone absent.
 */
@Composable
fun WearTodoHomeScreen(
    store: WearTodoStore,
    onOpenPage: (String) -> Unit,
    onQuickAdd: () -> Unit,
) {
    val catalog by store.catalog.collectAsStateWithLifecycle()
    val pending by store.pendingOps.collectAsStateWithLifecycle()
    WearTodoHomeContent(
        catalog = catalog,
        pendingCount = pending.size,
        onOpenPage = onOpenPage,
        onQuickAdd = onQuickAdd,
    )
}

/** Stateless home behind [WearTodoHomeScreen]: catalog/pending count are parameters for previews. */
@Composable
internal fun WearTodoHomeContent(
    catalog: WearTodoCatalog,
    pendingCount: Int,
    onOpenPage: (String) -> Unit,
    onQuickAdd: () -> Unit,
) {
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
            )
        }
        if (pendingCount > 0) {
            item {
                Text(
                    pluralStringResource(R.plurals.wear_pending, pendingCount, pendingCount),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        item {
            Chip(
                onClick = onQuickAdd,
                label = {
                    Text(stringResource(R.string.wear_quick_add), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        if (catalog.views.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(catalog.views, key = { it.key }) { view ->
                Chip(
                    onClick = { onOpenPage(view.key) },
                    label = { Text(view.title.ifBlank { view.key }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = {
                        Text(
                            pluralStringResource(R.plurals.wear_open_count, view.openCount, view.openCount),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
    }
}
