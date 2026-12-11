package com.vayunmathur.todo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.domain.DueShortcuts

/** What the selection bar can do to the selected tasks. */
interface BulkActions {
    fun clear()
    fun selectAll()
    fun complete()
    fun delete()
    fun move(listSyncId: String?)
    fun reschedule(dueAt: Long?)
    fun setPriority(priority: Int)

    /** Pushes the move-to-list dialog route; its entry applies the pick. */
    fun openMovePicker() {}

    /** Pushes the date-picker dialog route; its entry applies the pick. */
    fun openDatePicker() {}
}

/** Top bar shown while tasks are selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BulkActionBar(count: Int, actions: BulkActions) {
    var menu by rememberSaveable { mutableStateOf(false) }

    TopAppBar(
        title = {
            Text(
                pluralStringResource(R.plurals.selected_count, count, count),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        navigationIcon = { IconButton(onClick = actions::clear) { IconClose() } },
        actions = {
            IconButton(onClick = actions::complete) { IconCheck() }
            IconButton(onClick = actions::delete) { IconDelete() }
            IconButton(onClick = { menu = true }) { IconMoreVert() }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val item: @Composable (Int, () -> Unit) -> Unit = { label, onClick ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        onClick = {
                            menu = false
                            onClick()
                        },
                    )
                }
                item(R.string.select_all, actions::selectAll)
                item(R.string.move_to) { actions.openMovePicker() }
                HorizontalDivider()
                DueShortcuts.entries.forEach { shortcut ->
                    item(shortcut.label) { actions.reschedule(shortcut.dueAt()) }
                }
                item(R.string.pick_date) { actions.openDatePicker() }
                HorizontalDivider()
                for (p in 1..Todo.PRIORITY_MAX) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.priority_n, p)) },
                        onClick = {
                            menu = false
                            actions.setPriority(p)
                        },
                    )
                }
                item(R.string.no_priority) { actions.setPriority(Todo.PRIORITY_NONE) }
            }
        },
    )
}

private val DueShortcuts.label: Int
    get() = when (this) {
        DueShortcuts.TODAY -> R.string.bucket_today
        DueShortcuts.TOMORROW -> R.string.bucket_tomorrow
        DueShortcuts.NEXT_WEEK -> R.string.next_week
        DueShortcuts.NONE -> R.string.bucket_no_date
    }
