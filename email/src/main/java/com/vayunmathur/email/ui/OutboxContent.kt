package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.email.R
import com.vayunmathur.email.data.OutboxEntry
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider

/** Stateless outbox list slice, rendered by previews with fixed entries. */
@Composable
fun OutboxContent(
    outbox: List<OutboxEntry>,
    hasLoaded: Boolean,
    onDelete: (OutboxEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!hasLoaded && outbox.isEmpty()) {
        Box(modifier.fillMaxSize())
    } else if (outbox.isEmpty()) {
        EmptyState(title = stringResource(R.string.outbox_is_empty), modifier = modifier.fillMaxSize())
    } else {
        LazyColumn(modifier = modifier.fillMaxSize()) {
            items(outbox, key = { it.id }) { entry ->
                OutboxRow(entry = entry, onDelete = { onDelete(entry) })
                HorizontalDivider()
            }
        }
    }
}
