package com.vayunmathur.todo.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconInbox
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.library.ui.R as UiR

/** Pick the Inbox, a list, or a section inside a list. */
@Composable
fun ListSectionPickerDialog(
    lists: List<TodoList>,
    currentList: String?,
    currentSection: String?,
    onPick: (listSyncId: String?, section: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val check: @Composable (Boolean) -> (@Composable () -> Unit)? = { on -> if (on) ({ IconCheck() }) else null }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.list)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val inboxSelected = currentList == null
                ListItem(
                    headlineContent = {
                        Text(stringResource(R.string.view_inbox), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingContent = { IconInbox() },
                    trailingContent = check(inboxSelected),
                    modifier = Modifier.selectable(
                        selected = inboxSelected,
                        role = Role.RadioButton,
                        onClick = { onPick(null, null) },
                    ),
                )
                lists.forEach { list ->
                    val listSelected = currentList == list.syncId && currentSection == null
                    ListItem(
                        headlineContent = { Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            val color = list.color?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
                            Box(Modifier.size(16.dp).background(color, CircleShape))
                        },
                        trailingContent = check(listSelected),
                        modifier = Modifier.selectable(
                            selected = listSelected,
                            role = Role.RadioButton,
                            onClick = { onPick(list.syncId, null) },
                        ),
                    )
                    list.sections.forEach { section ->
                        val sectionSelected = currentList == list.syncId && currentSection == section
                        ListItem(
                            headlineContent = { Text(section, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingContent = check(sectionSelected),
                            modifier = Modifier
                                .selectable(
                                    selected = sectionSelected,
                                    role = Role.RadioButton,
                                    onClick = { onPick(list.syncId, section) },
                                )
                                .padding(start = 32.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
