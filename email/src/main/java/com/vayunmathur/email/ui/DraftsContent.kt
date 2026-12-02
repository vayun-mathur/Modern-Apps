package com.vayunmathur.email.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.email.R
import com.vayunmathur.email.data.DraftEntry
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText

/** Stateless drafts list slice, rendered by previews with fixed drafts. */
@Composable
fun DraftsContent(
    drafts: List<DraftEntry>,
    hasLoaded: Boolean,
    onOpenDraft: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!hasLoaded && drafts.isEmpty()) {
        Box(Modifier.fillMaxSize().then(modifier))
    } else if (drafts.isEmpty()) {
        EmptyState(title = stringResource(R.string.no_drafts), modifier = Modifier.fillMaxSize().then(modifier))
    } else {
        LazyColumn(modifier = Modifier.fillMaxSize().then(modifier)) {
            items(drafts, key = { it.id }) { d ->
                ListItem(
                    content = {
                        Text(
                            d.subject.ifBlank { stringResource(R.string.no_subject) },
                            modifier = Modifier.sharedText("email-draft-subject-${d.id}"),
                        )
                    },
                    supportingContent = {
                        val prefix = if (d.to.isNotBlank()) "To: ${d.to}  " else ""
                        Text(prefix + d.body.replace("\n", " ").take(80), maxLines = 2)
                    },
                    modifier = Modifier.clickable { onOpenDraft(d.id) },
                    trailingContent = {
                        IconButton(onClick = { onDelete(d.id) }) { com.vayunmathur.library.ui.IconDelete() }
                    },
                )
                HorizontalDivider()
            }
        }
    }
}
