package com.vayunmathur.books.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.domain.safeEnumValueOf
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Initial values shown inside [EpubHighlightDialog]. */
data class HighlightDialogState(
    val excerpt: String,
    val initialColor: HighlightColor,
    val initialNote: String,
    val canDelete: Boolean,
)

/** Callbacks for [EpubHighlightDialog]. */
data class HighlightDialogActions(
    val onSave: (HighlightColor, String) -> Unit,
    val onDelete: () -> Unit,
    val onDismiss: () -> Unit,
)

/** Dialog for creating, recoloring, annotating, or deleting an EPUB passage highlight. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpubHighlightDialog(
    state: HighlightDialogState,
    actions: HighlightDialogActions,
) {
    var selectedColorName by rememberSaveable { mutableStateOf(state.initialColor.name) }
    var noteText by rememberSaveable { mutableStateOf(state.initialNote) }
    val activeColor = safeEnumValueOf(selectedColorName, HighlightColor.YELLOW)

    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(stringResource(R.string.highlight_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(activeColor.argb),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = state.excerpt,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.highlight_color_label),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HighlightColor.entries.forEach { swatch ->
                        FilterChip(
                            selected = activeColor == swatch,
                            onClick = { selectedColorName = swatch.name },
                            leadingIcon = {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(swatch.argb).copy(alpha = 1f)),
                                )
                            },
                            label = { Text(colorLabel(swatch)) },
                        )
                    }
                }

                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text(stringResource(R.string.highlight_note_label)) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (state.canDelete) {
                    TextButton(onClick = actions.onDelete) {
                        Text(
                            text = stringResource(R.string.delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onSave(activeColor, noteText) }) {
                Text(stringResource(R.string.save))
            }
        },
    )
}

@Composable
private fun colorLabel(color: HighlightColor): String =
    stringResource(
        when (color) {
            HighlightColor.YELLOW -> R.string.color_yellow
            HighlightColor.GREEN -> R.string.color_green
            HighlightColor.BLUE -> R.string.color_blue
            HighlightColor.PINK -> R.string.color_pink
            HighlightColor.ORANGE -> R.string.color_orange
        },
    )
