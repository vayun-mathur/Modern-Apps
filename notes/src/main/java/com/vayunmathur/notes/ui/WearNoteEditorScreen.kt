package com.vayunmathur.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.WearNotesStore

/**
 * Quick-note create (syncId = null) and text-only edit. The text fields use
 * the watch system IME, whose microphone is the dictation path — speaking
 * the title/body is the intended way to fill them on a round screen. Save
 * queues the op locally; it is pending until the phone reflects it.
 */
@Composable
fun WearNoteEditorScreen(
    store: WearNotesStore,
    syncId: String?,
    onDone: () -> Unit,
) {
    val notes by store.notes.collectAsStateWithLifecycle()
    val existing = syncId?.let { id -> notes.firstOrNull { it.syncId == id } }
    WearNoteEditorContent(
        initialTitle = existing?.title.orEmpty(),
        initialBody = existing?.body.orEmpty(),
        onSave = { title, body ->
            if (syncId == null) store.createNote(title, body) else store.editNote(syncId, title, body)
        },
        onDone = onDone,
        syncId = syncId,
    )
}

/**
 * Stateless editor body behind [WearNoteEditorScreen]: initial text and the save sink
 * are parameters, so Compose previews (src/screenshotTest) render literal fixtures.
 * Editor state is keyed only on [syncId] so background sync snapshots never wipe
 * unsaved edits in progress.
 */
@Composable
internal fun WearNoteEditorContent(
    initialTitle: String,
    initialBody: String,
    onSave: (String, String) -> Unit,
    onDone: () -> Unit,
    syncId: String? = null,
) {
    var title by rememberSaveable(syncId) { mutableStateOf(initialTitle) }
    var body by rememberSaveable(syncId) { mutableStateOf(initialBody) }
    val canSave = title.isNotBlank() || body.isNotBlank()
    val listState = rememberScalingLazyListState()
    val titleLabel = stringResource(R.string.title)
    val noteLabel = stringResource(UiR.string.note)

    ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                titleLabel,
                style = MaterialTheme.typography.caption1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { heading() },
            )
        }
        item {
            WearEditorTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = titleLabel,
                singleLine = true,
                minHeight = 40.dp,
            )
        }
        item {
            Text(
                noteLabel,
                style = MaterialTheme.typography.caption1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { heading() },
            )
        }
        item {
            WearEditorTextField(
                value = body,
                onValueChange = { body = it },
                placeholder = noteLabel,
                singleLine = false,
                minHeight = 72.dp,
            )
        }
        item {
            Chip(
                onClick = {
                    if (canSave) {
                        onSave(title.trim(), body.trim())
                        onDone()
                    }
                },
                enabled = canSave,
                label = {
                    Text(
                        stringResource(R.string.wear_save),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                icon = { IconCheck(tint = LocalContentColor.current) },
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun WearEditorTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean,
    minHeight: Dp,
) {
    val shape = RoundedCornerShape(12.dp)
    val textStyle = MaterialTheme.typography.body2.copy(color = MaterialTheme.colors.onSurface)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default,
        ),
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colors.primary),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .clip(shape)
                .background(MaterialTheme.colors.surface)
                .border(1.dp, MaterialTheme.colors.onSurfaceVariant.copy(alpha = 0.5f), shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        decorationBox = { innerTextField ->
            Box(modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = minHeight)) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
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
