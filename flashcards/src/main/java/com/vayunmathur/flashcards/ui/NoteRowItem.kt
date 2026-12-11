package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.parseMarkdown

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteRowItem(
    row: NoteRow,
    selection: com.vayunmathur.library.ui.SelectionState<Long>,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    draggable: Boolean = false,
) {
    val fields = row.note.fieldList
    val muted = row.suspended
    val backPreview = fields.getOrNull(1).orEmpty().substringBefore('\n').take(60)
    ListItem(
        leadingContent = if (selection.isActive) {
            {
                // Visual only: the row's combinedClickable toggles selection so TalkBack
                // focuses one merged item rather than separate row + checkbox stops.
                Checkbox(
                    checked = selection.isSelected(row.note.id),
                    onCheckedChange = null,
                )
            }
        } else {
            null
        },
        headlineContent = {
            Text(
                parseMarkdown(row.note.sortField.substringBefore('\n').take(60), showMarkers = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = if (backPreview.isNotBlank()) {
            {
                Text(
                    parseMarkdown(backPreview, showMarkers = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            null
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (muted) {
                    Text(
                        stringResource(R.string.suspended_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                    )
                }
                if (row.cardCount != 1) {
                    Text(
                        pluralStringResource(R.plurals.card_count_badge, row.cardCount, row.cardCount),
                        maxLines = 1,
                    )
                }
                if (!selection.isActive && draggable) {
                    // Drag grip: not a button — the reorder modifier owns the gesture.
                    Box(
                        modifier = modifier.size(48.dp),
                        contentAlignment = Alignment.Center,
                    ) { IconDragHandle() }
                }
            }
        },
        modifier = Modifier
            .semantics { if (selection.isActive) selected = selection.isSelected(row.note.id) }
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress),
    )
}
