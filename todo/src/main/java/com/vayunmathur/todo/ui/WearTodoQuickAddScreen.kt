package com.vayunmathur.todo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.WearTodoStore

/**
 * Quick add: one text field (system IME microphone = dictation). The raw
 * text is queued as a QUICK_ADD op; the PHONE parses it with its
 * QuickAddParser, so dates, lists, tags and priorities work exactly as on
 * the phone and the new task lands in the page it was added from.
 */
@Composable
fun WearTodoQuickAddScreen(
    store: WearTodoStore,
    pageKey: String,
    onDone: () -> Unit,
) {
    WearTodoQuickAddContent(
        initialText = "",
        onSave = { text -> if (text.isNotBlank()) store.quickAdd(text, pageKey) },
        onDone = onDone,
    )
}

/** Stateless quick-add behind [WearTodoQuickAddScreen]: the save sink is a parameter for previews. */
@Composable
internal fun WearTodoQuickAddContent(initialText: String, onSave: (String) -> Unit, onDone: () -> Unit) {
    var text by rememberSaveable(initialText) { mutableStateOf(initialText) }
    val fieldShape = RoundedCornerShape(12.dp)
    val inputLabel = stringResource(R.string.wear_task_input_cd)
    val submit = {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            onSave(trimmed)
            onDone()
        }
    }

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item {
            Text(
                stringResource(R.string.wear_quick_add),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
            )
        }
        item {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colors.primary),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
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
                    .semantics { contentDescription = inputLabel },
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.add_task_hint),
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
        item {
            Chip(
                onClick = submit,
                enabled = text.isNotBlank(),
                label = { Text(stringResource(R.string.wear_save), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}
