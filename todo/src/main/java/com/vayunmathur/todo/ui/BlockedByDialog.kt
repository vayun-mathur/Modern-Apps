package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.library.ui.R as UiR

private val StringSetSaver = Saver<Set<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)

/** Choose which open tasks must be done before this one. */
@Composable
fun BlockedByDialog(
    candidates: List<Todo>,
    selected: List<String>,
    onSet: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by rememberSaveable(selected, stateSaver = StringSetSaver) { mutableStateOf(selected.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.blocked_by)) },
        text = {
            if (candidates.isEmpty()) {
                Text(stringResource(R.string.empty_title), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(candidates, key = { it.syncId }) { todo ->
                        val on = todo.syncId in chosen
                        val toggle = { chosen = if (on) chosen - todo.syncId else chosen + todo.syncId }
                        ListItem(
                            headlineContent = {
                                Text(
                                    todo.title.ifBlank { stringResource(R.string.untitled) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingContent = { Checkbox(checked = on, onCheckedChange = null) },
                            modifier = Modifier.toggleable(
                                value = on,
                                role = Role.Checkbox,
                                onValueChange = { toggle() },
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSet(chosen.toList()) }) { Text(stringResource(R.string.done_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
