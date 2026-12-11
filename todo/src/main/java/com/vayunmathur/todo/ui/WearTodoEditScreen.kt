package com.vayunmathur.todo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoPage
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.overlayPendingTasks
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.WearTodoStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Watch-sized task edit: title (system IME, whose microphone is the
 * dictation path), due shortcuts (none/today/tomorrow/next week, sent as
 * local-midnight millis the phone stores as an all-day due date), and
 * priority. Save queues an EDIT op; the phone applies and republishes.
 */
@Composable
fun WearTodoEditScreen(
    store: WearTodoStore,
    syncId: String,
    pageKey: String,
    onDone: () -> Unit,
) {
    val pagesMap by store.pages.collectAsStateWithLifecycle()
    val pending by store.pendingOps.collectAsStateWithLifecycle()
    val existing = resolveEditTask(pagesMap, pending, syncId, pageKey)
    WearTodoEditContent(
        syncId = syncId,
        initialTitle = existing?.title.orEmpty(),
        initialDueAt = existing?.dueAt,
        initialPriority = existing?.priority ?: 0,
        onSave = { title, dueAt, clearDue, priority ->
            store.edit(
                syncId = syncId,
                title = title,
                dueAt = dueAt,
                clearDue = clearDue,
                priority = priority,
                pageKey = pageKey,
            )
        },
        onDone = onDone,
    )
}

/**
 * Resolves the freshest cached copy of [syncId] with [pendingOps] overlaid:
 * checks [pageKey]'s slices first, then falls back to the newest cached slice
 * across all pages so the editor never opens a stale copy or misses pending edits.
 */
internal fun resolveEditTask(
    pagesMap: Map<String, WearTodoPage>,
    pendingOps: List<WearTodoOp>,
    syncId: String,
    pageKey: String,
): WearTodoTask? {
    val pageTasks = overlayPendingTasks(
        pagesMap.values
            .filter { it.pageKey == pageKey }
            .sortedBy { it.offset }
            .flatMap { it.tasks }
            .distinctBy { it.syncId },
        pendingOps,
    )
    pageTasks.firstOrNull { it.syncId == syncId }?.let { return it }
    val allFreshest = overlayPendingTasks(
        pagesMap.values
            .sortedByDescending { it.generatedAtMillis }
            .flatMap { it.tasks }
            .distinctBy { it.syncId },
        pendingOps,
    )
    return allFreshest.firstOrNull { it.syncId == syncId }
}

/** Stateless edit behind [WearTodoEditScreen]: initial values/save sink are parameters for previews. */
@Composable
internal fun WearTodoEditContent(
    initialTitle: String,
    initialDueAt: Long?,
    initialPriority: Int,
    onSave: (String?, Long?, Boolean, Int) -> Unit,
    onDone: () -> Unit,
    syncId: String = "",
) {
    // Key editor state only on syncId so background sync updates never wipe unsaved edits.
    var title by rememberSaveable(syncId) { mutableStateOf(initialTitle) }
    var dueAt by rememberSaveable(syncId) { mutableStateOf(initialDueAt) }
    var clearDue by rememberSaveable(syncId) { mutableStateOf(false) }
    var dueChanged by rememberSaveable(syncId) { mutableStateOf(false) }
    var priority by rememberSaveable(syncId) { mutableIntStateOf(initialPriority) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    fun startOfDay(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    val selectedDate = dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    val fieldShape = RoundedCornerShape(12.dp)
    val titleInputLabel = stringResource(R.string.wear_title_input_cd)

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item {
            Text(
                stringResource(R.string.wear_edit),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
            )
        }
        item {
            BasicTextField(
                value = title,
                onValueChange = { title = it },
                textStyle = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colors.primary),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(fieldShape)
                    .background(MaterialTheme.colors.surface)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colors.onSurfaceVariant.copy(alpha = 0.5f),
                        shape = fieldShape,
                    )
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .semantics { contentDescription = titleInputLabel },
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (title.isEmpty()) {
                            Text(
                                text = stringResource(R.string.todo_title),
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        val dueOptions: List<Triple<Int, Boolean, () -> Unit>> = listOf(
            Triple(
                R.string.wear_due_none,
                dueAt == null,
            ) {
                dueChanged = true
                clearDue = true
                dueAt = null
            },
            Triple(
                R.string.wear_due_today,
                selectedDate == today,
            ) {
                dueChanged = true
                clearDue = false
                dueAt = startOfDay(today)
            },
            Triple(
                R.string.wear_due_tomorrow,
                selectedDate == today.plusDays(1),
            ) {
                dueChanged = true
                clearDue = false
                dueAt = startOfDay(today.plusDays(1))
            },
            Triple(
                R.string.wear_due_next_week,
                selectedDate == today.plusWeeks(1),
            ) {
                dueChanged = true
                clearDue = false
                dueAt = startOfDay(today.plusWeeks(1))
            },
        )
        dueOptions.forEach { (label, isSelected, apply) ->
            item {
                Chip(
                    onClick = apply,
                    label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = if (isSelected) {
                        ChipDefaults.primaryChipColors()
                    } else {
                        ChipDefaults.secondaryChipColors()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .semantics { selected = isSelected },
                )
            }
        }
        for (p in 0..4) {
            item {
                val isSelected = priority == p
                Chip(
                    onClick = { priority = p },
                    label = {
                        Text(
                            if (p == 0) {
                                stringResource(R.string.no_priority)
                            } else {
                                stringResource(R.string.priority_n, p)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = if (isSelected) {
                        ChipDefaults.primaryChipColors()
                    } else {
                        ChipDefaults.secondaryChipColors()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .semantics { selected = isSelected },
                )
            }
        }
        item {
            Chip(
                onClick = {
                    val savedDueAt = if (dueChanged && !clearDue) dueAt else null
                    val savedClearDue = dueChanged && clearDue
                    onSave(title.trim().takeIf { it.isNotEmpty() }, savedDueAt, savedClearDue, priority)
                    onDone()
                },
                enabled = title.isNotBlank(),
                label = { Text(stringResource(R.string.wear_save), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}

/** Every cached task across pages, newest slice first (edit/detail fallbacks). */
internal fun WearTodoStore.pagesForAll() =
    pages.value.values
        .sortedByDescending { it.generatedAtMillis }
        .flatMap { it.tasks }
        .distinctBy { it.syncId }
