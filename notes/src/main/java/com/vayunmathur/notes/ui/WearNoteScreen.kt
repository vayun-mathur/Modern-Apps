package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.library.wearlink.notes.isEditableOnWatch
import com.vayunmathur.library.wearlink.wearDeleteItem
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.WearNotesStore
import com.vayunmathur.notes.sync.WearLinkBridge
import kotlinx.coroutines.launch

/**
 * One note: title plus its (bounded) full text. Edit is offered only for
 * text-only, non-truncated notes; delete for every note. Both queue an op for
 * the phone — this screen never claims the phone has applied anything.
 */
@Composable
fun WearNoteScreen(
    store: WearNotesStore,
    syncId: String,
    onEdit: (String) -> Unit,
    onBack: () -> Unit,
) {
    val notes by store.notes.collectAsStateWithLifecycle()
    val note = notes.firstOrNull { it.syncId == syncId }
    WearNoteContent(
        note = note,
        onEdit = onEdit,
        onDelete = {
            store.deleteNote(it)
            onBack()
        },
    )
}

/**
 * Stateless note body behind [WearNoteScreen]: the note is a parameter, so Compose
 * previews (src/screenshotTest) render a literal fixture with no store.
 */
@Composable
internal fun WearNoteContent(
    note: WearNote?,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val untitled = stringResource(R.string.untitled)
    val deleteLabel = stringResource(R.string.wear_delete)

    ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        if (note == null) {
            item {
                Text(
                    stringResource(R.string.wear_note_not_found),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    note.title.ifBlank { untitled },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { heading() },
                )
            }
            if (note.body.isNotBlank()) {
                item {
                    Text(
                        note.body,
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            if (note.bodyTruncated || note.titleTruncated) {
                item {
                    Text(
                        stringResource(R.string.wear_body_truncated),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            if (!note.textOnly) {
                item {
                    Text(
                        stringResource(R.string.wear_read_only_rich),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            } else if (note.isEditableOnWatch()) {
                item {
                    WearFilledButton(
                        label = stringResource(R.string.wear_edit),
                        onClick = { onEdit(note.syncId) },
                        icon = { IconEdit(tint = LocalContentColor.current) },
                    )
                }
            }
        }
        wearOpenOnPhoneItem(
            onClick = {
                val payload = note?.syncId?.encodeToByteArray() ?: ByteArray(0)
                scope.launch {
                    WearLinkBridge.get(context).sendMessage("/notes/open-on-phone", payload)
                }
            },
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
        if (note != null) {
            wearDeleteItem(
                label = deleteLabel,
                onClick = { onDelete(note.syncId) },
                icon = { IconDelete(tint = LocalContentColor.current) },
            )
        }
    }
}
