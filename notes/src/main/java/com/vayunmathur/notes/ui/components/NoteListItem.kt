package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ReorderableLazyListState
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.reorderDragHandle
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.Note

/**
 * One note row in [com.vayunmathur.notes.ui.NotesListScreen]: title, optional first-line
 * body preview and tags, multi-select / two-pane active highlight, and optional 48dp
 * reorder drag handle.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteListItem(
    note: Note,
    isSelected: Boolean,
    isActive: Boolean,
    showDragHandle: Boolean,
    elevation: Dp,
    reorderState: ReorderableLazyListState,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val preview =
        remember(note.content) {
            note.content
                .lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
        }
    val selectNoteLabel = stringResource(R.string.select_note)
    val containerColor =
        when {
            isSelected -> MaterialTheme.colorScheme.primaryContainer
            isActive -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surface
        }

    Surface(modifier = modifier, shadowElevation = elevation) {
        ListItem(
            content = {
                Text(
                    note.title.ifBlank { stringResource(R.string.untitled) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.sharedText("note-title-${note.id}"),
                )
            },
            modifier =
                Modifier
                    .combinedClickable(
                        onLongClickLabel = selectNoteLabel,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    ).semantics { selected = isSelected || isActive },
            supportingContent =
                if (preview.isNotEmpty() || note.tags.isNotEmpty()) {
                    {
                        Column {
                            if (preview.isNotEmpty()) {
                                Text(
                                    preview,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            NoteTagsLine(note.tags)
                        }
                    }
                } else {
                    null
                },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showDragHandle) {
                        // Drag handle demoted from IconButton: the grip is
                        // not a button — reorderDragHandle owns the gesture
                        // (NoDeadClick lint).
                        Box(
                            modifier =
                                Modifier.size(48.dp).reorderDragHandle(
                                    reorderState = reorderState,
                                    key = note.id,
                                    onDragStarted = {
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.GestureThresholdActivate,
                                        )
                                    },
                                    onDragStopped = {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            IconDragHandle()
                        }
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = containerColor),
            elevation = ListItemDefaults.elevation(elevation = elevation),
        )
    }
}
