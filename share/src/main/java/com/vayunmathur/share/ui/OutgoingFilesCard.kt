package com.vayunmathur.share.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.share.R
import com.vayunmathur.library.ui.R as UiR

private const val MAX_PREVIEW_FILES = 5

@Composable
fun OutgoingFilesCard(
    uris: List<Uri>,
    displayNames: List<String>,
    onPickFiles: () -> Unit,
    onClear: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (uris.isEmpty()) stringResource(R.string.share_no_files_selected)
                else pluralStringResource(R.plurals.share_files_selected, uris.size, uris.size),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (uris.isNotEmpty()) {
                displayNames.take(MAX_PREVIEW_FILES).forEach { name ->
                    Text(
                        "• $name",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val extraCount = displayNames.size - MAX_PREVIEW_FILES
                if (extraCount > 0) {
                    Text(
                        stringResource(R.string.share_more_files, extraCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickFiles) {
                    Text(
                        stringResource(
                            if (uris.isEmpty()) R.string.share_pick_files else R.string.share_add_files,
                        ),
                    )
                }
                if (uris.isNotEmpty()) {
                    OutlinedButton(onClick = onClear) { Text(stringResource(UiR.string.clear)) }
                }
            }
        }
    }
}
