package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.overlayPendingTasks
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.WearTodoStore
import com.vayunmathur.todo.sync.WearLinkBridge
import kotlinx.coroutines.launch

/**
 * One phone `Route.TodoList` page at watch size: cached slices of the view
 * in phone order (group labels kept), pending ops overlaid, with explicit
 * "load more" paging — the next slice is requested from the phone and the
 * cached slices keep rendering while it is in flight or unreachable.
 */
@Composable
fun WearTodoPageScreen(
    store: WearTodoStore,
    pageKey: String,
    onOpenTask: (String) -> Unit,
    onQuickAdd: () -> Unit,
) {
    val pagesMap by store.pages.collectAsStateWithLifecycle()
    val pending by store.pendingOps.collectAsStateWithLifecycle()
    val catalog by store.catalog.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val linkState by WearLinkBridge.get(context).state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val slices = pagesMap.values.filter { it.pageKey == pageKey }.sortedBy { it.offset }
    val title = slices.firstOrNull()?.title
        ?: catalog.views.firstOrNull { it.key == pageKey }?.title
        ?: pageKey
    val allTasks = overlayPendingTasks(
        slices.flatMap { it.tasks }.distinctBy { it.syncId },
        pending,
    )
    val last = slices.lastOrNull()
    val hasMore = last?.hasMore == true

    LaunchedEffect(pageKey, linkState) {
        if (slices.isEmpty() || linkState is WearLinkState.Connected) {
            WearLinkBridge.requestPage(context, pageKey, 0)
        }
    }
    WearTodoPageContent(
        title = title,
        tasks = allTasks,
        slicesEmpty = slices.isEmpty(),
        hasMore = hasMore,
        onOpenTask = onOpenTask,
        onQuickAdd = onQuickAdd,
        onLoadMore = { scope.launch { WearLinkBridge.requestPage(context, pageKey, last?.nextOffset ?: 0) } },
    )
}

/** Stateless page behind [WearTodoPageScreen]: title/tasks/paging are parameters for previews. */
@Composable
internal fun WearTodoPageContent(
    title: String,
    tasks: List<WearTodoTask>,
    slicesEmpty: Boolean,
    hasMore: Boolean,
    onOpenTask: (String) -> Unit,
    onQuickAdd: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val allTasks = tasks
    val untitledLabel = stringResource(R.string.untitled)
    val overdueLabel = stringResource(R.string.bucket_overdue)
    val doneState = stringResource(R.string.state_completed)
    val openState = stringResource(R.string.state_not_completed)

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item {
            Text(
                title,
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
            )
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
        if (slicesEmpty) {
            item {
                Text(
                    stringResource(R.string.wear_no_page),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else if (allTasks.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.empty_title),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(allTasks, key = { it.syncId }) { task ->
                val meta = listOfNotNull(
                    task.groupLabel.takeIf { it.isNotBlank() },
                    task.listName,
                    if (task.priority > 0) "P${task.priority}" else null,
                    if (task.overdue) overdueLabel else null,
                ).joinToString(" · ")
                Chip(
                    onClick = { onOpenTask(task.syncId) },
                    label = {
                        Text(
                            (if (task.done) "✓ " else "") + task.title.ifBlank { untitledLabel },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = meta.takeIf { it.isNotEmpty() }?.let {
                        { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .semantics { stateDescription = if (task.done) doneState else openState },
                )
            }
        }
        if (hasMore) {
            item {
                Chip(
                    onClick = onLoadMore,
                    label = {
                        Text(stringResource(R.string.wear_load_more), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
    }
}
