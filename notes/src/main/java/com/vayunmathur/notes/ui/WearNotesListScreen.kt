package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.WearNotesStore

/** Round-screen recent-notes list: most recently updated first, from the local store (offline-safe). */
@Composable
fun WearNotesListScreen(
    store: WearNotesStore,
    onOpenNote: (String) -> Unit,
    onCreateNote: () -> Unit,
) {
    val notes by store.notes.collectAsStateWithLifecycle()
    val pending by store.pendingOps.collectAsStateWithLifecycle()
    WearNotesListContent(notes = notes, pendingCount = pending.size, onOpenNote = onOpenNote, onCreateNote = onCreateNote)
}

/**
 * Stateless list body behind [WearNotesListScreen]: notes/pending count are parameters,
 * so Compose previews (src/screenshotTest) render literal fixtures with no store or phone.
 */
@Composable
internal fun WearNotesListContent(
    notes: List<WearNote>,
    pendingCount: Int,
    onOpenNote: (String) -> Unit,
    onCreateNote: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val untitled = stringResource(R.string.untitled)

    ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .semantics { heading() },
            )
        }
        if (pendingCount > 0) {
            item {
                Text(
                    pluralStringResource(R.plurals.wear_pending, pendingCount, pendingCount),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.wear_new_note),
                onClick = onCreateNote,
                icon = { IconAdd(tint = LocalContentColor.current) },
            )
        }
        if (notes.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(notes, key = { it.syncId }) { note ->
                val preview = note.body.replace('\n', ' ').trim()
                Chip(
                    onClick = { onOpenNote(note.syncId) },
                    label = {
                        Text(
                            note.title.ifBlank { untitled },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = if (preview.isNotEmpty()) {
                        {
                            Text(
                                preview,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        null
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
    }
}
