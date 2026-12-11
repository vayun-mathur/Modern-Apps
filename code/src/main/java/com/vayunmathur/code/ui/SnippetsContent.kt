package com.vayunmathur.code.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Stateless snippet list, rendered directly by screenshot previews. */
@Composable
fun SnippetsContent(
    snippets: List<UserSnippet>,
    onAdd: () -> Unit,
    onEdit: (Int) -> Unit,
    onDelete: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Button(onClick = onAdd, modifier = Modifier.padding(16.dp)) {
            Text(stringResource(R.string.add_snippet))
        }
        if (snippets.isEmpty()) {
            Text(
                stringResource(R.string.no_snippets),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(snippets) { index, snippet ->
                    SnippetRow(
                        snippet = snippet,
                        onEdit = { onEdit(index) },
                        onDelete = { onDelete(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SnippetRow(
    snippet: UserSnippet,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val editCd = stringResource(R.string.edit_snippet_cd, snippet.trigger)
    val deleteCd = stringResource(R.string.delete_snippet_cd, snippet.trigger)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onEdit)
                .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                snippet.trigger,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                languageLabel(snippet.languageId),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onEdit,
            modifier = Modifier.semantics { contentDescription = editCd },
        ) { IconEdit(Modifier.clearAndSetSemantics {}) }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.semantics { contentDescription = deleteCd },
        ) { IconDelete(Modifier.clearAndSetSemantics {}) }
    }
}

@Composable
private fun languageLabel(languageId: String?): String =
    if (languageId == null) {
        stringResource(R.string.all_languages)
    } else {
        Language.entries.firstOrNull { it.name == languageId }?.label ?: languageId
    }
