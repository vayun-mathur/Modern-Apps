package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.WearListScaffold
import com.vayunmathur.library.wearlink.wearDeleteItem
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.WearNotesStore

/**
 * Watch delete confirmation screen for `WearRoute.DeleteNote`. Queues the
 * delete op only after an explicit tap on the red Delete button.
 */
@Composable
fun WearDeleteNoteScreen(
    store: WearNotesStore,
    syncId: String,
    onConfirmDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val notes by store.notes.collectAsStateWithLifecycle()
    val noteTitle =
        notes
            .firstOrNull { it.syncId == syncId }
            ?.title
            ?.trim()
            .orEmpty()
    WearDeleteNoteContent(
        noteTitle = noteTitle,
        onConfirm = onConfirmDelete,
        onCancel = onCancel,
    )
}

/**
 * Stateless body behind [WearDeleteNoteScreen] for tests and previews.
 */
@Composable
internal fun WearDeleteNoteContent(
    noteTitle: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val title = pluralStringResource(R.plurals.delete_note_title, 1, 1)
    val deleteLabel = stringResource(R.string.wear_delete)
    val message =
        if (noteTitle.isNotBlank()) {
            stringResource(R.string.delete_note_named_message, noteTitle)
        } else {
            pluralStringResource(R.plurals.delete_note_message, 1, 1)
        }

    WearListScaffold(
        title = stringResource(R.string.app_name),
        state = listState,
    ) {
        item {
            Text(
                title,
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { heading() },
            )
        }
        item {
            Text(
                message,
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.cancel),
                onClick = onCancel,
                icon = { IconClose(tint = LocalContentColor.current) },
            )
        }
        wearDeleteItem(
            label = deleteLabel,
            onClick = onConfirm,
            icon = { IconDelete(tint = LocalContentColor.current) },
        )
    }
}
