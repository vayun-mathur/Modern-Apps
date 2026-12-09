package com.vayunmathur.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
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
    val notes by store.notes.collectAsState()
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
    var title by remember(syncId) { mutableStateOf(initialTitle) }
    var body by remember(syncId) { mutableStateOf(initialBody) }
    val listState = rememberScalingLazyListState()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                stringResource(R.string.wear_title_hint),
                style = MaterialTheme.typography.caption1,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        item {
            WearEditorTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = stringResource(R.string.wear_title_placeholder),
                singleLine = true,
                minHeight = 40.dp,
            )
        }
        item {
            Text(
                stringResource(R.string.wear_body_hint),
                style = MaterialTheme.typography.caption1,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        item {
            WearEditorTextField(
                value = body,
                onValueChange = { body = it },
                placeholder = stringResource(R.string.wear_body_placeholder),
                singleLine = false,
                minHeight = 72.dp,
            )
        }
        item {
            Chip(
                onClick = {
                    onSave(title.trim(), body.trim())
                    onDone()
                },
                label = { Text(stringResource(R.string.wear_save), maxLines = 1) },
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
                    )
                }
                innerTextField()
            }
        },
    )
}
