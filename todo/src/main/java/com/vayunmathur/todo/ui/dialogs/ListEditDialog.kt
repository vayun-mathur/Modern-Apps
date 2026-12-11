package com.vayunmathur.todo.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.ui.LIST_ICON_KEYS
import com.vayunmathur.todo.ui.ListIcon
import com.vayunmathur.library.ui.R as UiR

private val SectionListSaver = Saver<List<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it.toList() },
)

/** Create or edit a list: name, colour, icon and sections. Deleting moves its tasks to the Inbox. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListEditDialog(
    list: TodoList?,
    onSave: (TodoList) -> Unit,
    onDelete: ((TodoList) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val base = remember(list?.syncId) { list ?: TodoList() }
    var name by rememberSaveable(list?.syncId) { mutableStateOf(base.name) }
    var color by rememberSaveable(list?.syncId) { mutableStateOf(base.color) }
    var icon by rememberSaveable(list?.syncId) { mutableStateOf(base.icon) }
    var sections by rememberSaveable(list?.syncId, stateSaver = SectionListSaver) { mutableStateOf(base.sections) }
    var newSection by rememberSaveable(list?.syncId) { mutableStateOf("") }
    val addSection = {
        val s = newSection.trim()
        if (s.isNotEmpty() && s !in sections) sections = sections + s
        newSection = ""
    }
    val moveUpLabel = stringResource(R.string.move_section_up)
    val removeSectionLabel = stringResource(R.string.remove_section)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (list == null) R.string.new_list else R.string.edit_list)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.list_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LIST_COLOR_OPTIONS.forEach { (c, labelRes) ->
                        val isSelected = color == c
                        val colorLabel = stringResource(labelRes)
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { color = c },
                                )
                                .semantics { contentDescription = colorLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .background(Color(c), CircleShape)
                                    .border(
                                        if (isSelected) 3.dp else 0.dp,
                                        MaterialTheme.colorScheme.onSurface,
                                        CircleShape,
                                    ),
                            )
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LIST_ICON_KEYS.forEach { key ->
                        val isSelected = (icon ?: "list") == key
                        IconButton(
                            onClick = { icon = key },
                            modifier = Modifier.semantics { selected = isSelected },
                        ) {
                            ListIcon(
                                key,
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                Text(stringResource(R.string.sections), style = MaterialTheme.typography.titleSmall)
                sections.forEachIndexed { i, section ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(section, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (i > 0) {
                            IconButton(
                                onClick = { sections = sections.toMutableList().apply { add(i - 1, removeAt(i)) } },
                                modifier = Modifier.semantics { contentDescription = moveUpLabel },
                            ) {
                                IconKeyboardArrowUp()
                            }
                        }
                        IconButton(
                            onClick = { sections = sections - section },
                            modifier = Modifier.semantics { contentDescription = removeSectionLabel },
                        ) { IconClose() }
                    }
                }
                OutlinedTextField(
                    value = newSection,
                    onValueChange = { newSection = it },
                    placeholder = { Text(stringResource(R.string.add_section)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { addSection() }),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        TextButton(enabled = newSection.isNotBlank(), onClick = addSection) {
                            Text(stringResource(R.string.add))
                        }
                    },
                )
                if (list != null && onDelete != null) {
                    TextButton(onClick = { onDelete(list) }) {
                        Text(stringResource(R.string.delete_list), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(base.copy(name = name.trim(), color = color, icon = icon, sections = sections)) },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}

private val LIST_COLOR_OPTIONS = listOf(
    0xFFE53935.toInt() to R.string.list_color_red,
    0xFFFB8C00.toInt() to R.string.list_color_orange,
    0xFFFDD835.toInt() to R.string.list_color_yellow,
    0xFF43A047.toInt() to R.string.list_color_green,
    0xFF00ACC1.toInt() to R.string.list_color_teal,
    0xFF1E88E5.toInt() to R.string.list_color_blue,
    0xFF8E24AA.toInt() to R.string.list_color_purple,
    0xFF6D4C41.toInt() to R.string.list_color_brown,
)
