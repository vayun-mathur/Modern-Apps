package com.vayunmathur.books.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.LibraryQuery
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Dialog showing detailed metadata for a library book plus finish and remove actions. */
@Composable
fun BookDetailsDialog(
    book: BookItem,
    onToggleFinished: (Boolean) -> Unit,
    onRequestDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val formatLabel =
        stringResource(
            if (book.format == BookFormat.EPUB) R.string.format_epub else R.string.format_cbz,
        )
    val progressText =
        if (book.finished) {
            stringResource(R.string.status_finished)
        } else {
            stringResource(R.string.progress_percent, book.progressPercent)
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_details_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                DetailRow(
                    label = stringResource(R.string.detail_author),
                    value = book.author.ifBlank { stringResource(R.string.author_unknown) },
                )
                DetailRow(label = stringResource(R.string.detail_format), value = formatLabel)
                DetailRow(label = stringResource(R.string.detail_progress), value = progressText)
                DetailRow(
                    label = stringResource(R.string.detail_size),
                    value = LibraryQuery.formatFileSize(book.fileSizeBytes),
                )
                HorizontalDivider()
                OutlinedButton(
                    onClick = { onToggleFinished(!book.finished) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            if (book.finished) R.string.action_mark_unread else R.string.action_mark_finished,
                        ),
                    )
                }
                TextButton(
                    onClick = onRequestDelete,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.action_remove_book),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}
