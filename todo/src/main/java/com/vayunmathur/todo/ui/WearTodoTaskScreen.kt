package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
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
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.ui.IconSnooze
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.overlayPendingTasks
import com.vayunmathur.library.wearlink.wearDeleteItem
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.WearTodoStore
import com.vayunmathur.todo.sync.WearLinkBridge
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One phone task-detail page at watch size: notes, due/list/priority/tags/
 * recurrence, subtasks (checkable), and the two-way actions the phone UI
 * has that fit a watch — complete/reopen, snooze, edit, delete (via its
 * confirmation route). Every action queues an op for the phone.
 */
@Composable
fun WearTodoTaskScreen(
    store: WearTodoStore,
    syncId: String,
    pageKey: String,
    onEdit: (String) -> Unit,
    onConfirmDelete: (String) -> Unit,
) {
    val pagesMap by store.pages.collectAsStateWithLifecycle()
    val pending by store.pendingOps.collectAsStateWithLifecycle()
    val allTasks = overlayPendingTasks(
        pagesMap.values
            .filter { it.pageKey == pageKey }
            .sortedBy { it.offset }
            .flatMap { it.tasks }
            .distinctBy { it.syncId },
        pending,
    )
    val task = allTasks.firstOrNull { it.syncId == syncId }
        // A subtask opened from its parent renders from the parent's entry.
        ?: allTasks.firstOrNull { parent -> parent.subtasks.any { it.syncId == syncId } }
            ?.let { parent ->
                val sub = parent.subtasks.first { it.syncId == syncId }
                WearTodoTask(
                    syncId = sub.syncId,
                    title = sub.title,
                    done = sub.done,
                )
            }
    WearTodoTaskContent(
        task = task,
        onToggleSubtask = { id, done -> store.setDone(id, done, pageKey) },
        onSetDone = { id, done -> store.setDone(id, done, pageKey) },
        onSnooze = { id, tomorrow -> store.snooze(id, tomorrow, pageKey) },
        onEdit = onEdit,
        onConfirmDelete = onConfirmDelete,
    )
}

/** Stateless task detail behind [WearTodoTaskScreen]: the task is a parameter for previews. */
@Composable
internal fun WearTodoTaskContent(
    task: WearTodoTask?,
    onToggleSubtask: (String, Boolean) -> Unit,
    onSetDone: (String, Boolean) -> Unit,
    onSnooze: (String, Boolean) -> Unit,
    onEdit: (String) -> Unit,
    onConfirmDelete: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val untitledLabel = stringResource(R.string.untitled)
    val repeatsLabel = stringResource(R.string.wear_repeats)
    val blockedLabel = stringResource(R.string.blocked)
    val deleteLabel = stringResource(R.string.wear_delete)
    val doneState = stringResource(R.string.state_completed)
    val openState = stringResource(R.string.state_not_completed)
    val dueMeta = task?.dueAt?.let { due ->
        val date = Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault())
        stringResource(R.string.wear_due_date, DateTimeFormatter.ofPattern("EEE d MMM").format(date))
    }
    val priorityMeta = task?.priority?.takeIf { it > 0 }?.let { stringResource(R.string.priority_n, it) }

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        if (task == null) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    task.title.ifBlank { untitledLabel },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
                )
            }
            val meta = listOfNotNull(
                dueMeta,
                task.listName,
                priorityMeta,
                task.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" },
                task.recurrence?.let { repeatsLabel },
                if (task.blocked) blockedLabel else null,
            )
            if (meta.isNotEmpty()) {
                item {
                    Text(
                        meta.joinToString(" · "),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            if (task.notes.isNotBlank()) {
                item {
                    Text(
                        task.notes,
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            if (task.notesTruncated) {
                item {
                    Text(
                        stringResource(R.string.wear_notes_truncated),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            if (task.subtasks.isNotEmpty()) {
                items(task.subtasks, key = { it.syncId }) { sub ->
                    Chip(
                        onClick = { onToggleSubtask(sub.syncId, !sub.done) },
                        label = {
                            Text(
                                (if (sub.done) "✓ " else "") + sub.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .semantics {
                                role = Role.Checkbox
                                stateDescription = if (sub.done) doneState else openState
                            },
                    )
                }
            }
            item {
                Chip(
                    onClick = { onSetDone(task.syncId, !task.done) },
                    label = {
                        Text(
                            stringResource(
                                if (task.done) R.string.wear_uncomplete else R.string.wear_complete,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    icon = { IconCheck(tint = LocalContentColor.current) },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            item {
                Chip(
                    onClick = { onSnooze(task.syncId, false) },
                    label = {
                        Text(stringResource(R.string.wear_snooze_hour), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    icon = { IconSnooze(tint = LocalContentColor.current) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            item {
                Chip(
                    onClick = { onSnooze(task.syncId, true) },
                    label = {
                        Text(
                            stringResource(R.string.wear_snooze_tomorrow),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    icon = { IconSnooze(tint = LocalContentColor.current) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            item {
                Chip(
                    onClick = { onEdit(task.syncId) },
                    label = { Text(stringResource(R.string.wear_edit), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { IconEdit(tint = LocalContentColor.current) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        wearOpenOnPhoneItem(
            onClick = {
                scope.launch {
                    WearLinkBridge.get(context).sendMessage(
                        "/todo/open-on-phone",
                        (task?.syncId ?: "").encodeToByteArray(),
                    )
                }
            },
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
        if (task != null) {
            wearDeleteItem(
                label = deleteLabel,
                onClick = { onConfirmDelete(task.syncId) },
                icon = { IconDelete(tint = LocalContentColor.current) },
            )
        }
    }
}
