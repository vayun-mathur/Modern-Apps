package com.vayunmathur.news.ui.dialogs

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.news.R
import com.vayunmathur.news.domain.CuratedFeed
import com.vayunmathur.news.domain.CuratedFeedExpr
import com.vayunmathur.news.domain.CuratedFeedQuery
import com.vayunmathur.news.domain.ParseResult

private val QUICK_INSERT_SNIPPETS =
    listOf(
        "AND",
        "OR",
        "NOT",
        "()",
        "source=",
        "topic=",
        "contains=",
        "author=",
        "location=",
        "title=",
        "lang=",
        "date>=",
        "age<=",
    )

/**
 * Dialog route (`DialogPage()`) for creating or editing a boolean curated feed,
 * with live syntax validation, live match-count preview against loaded stories,
 * quick-insert operator/field chips, and clickable source/topic suggestions.
 */
@Composable
fun CuratedFeedEditorDialog(
    existing: CuratedFeed?,
    suggestedSources: List<String>,
    suggestedTopics: List<String>,
    countMatches: (CuratedFeedExpr) -> Int,
    onSave: (name: String, query: String) -> Unit,
    onRequestDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    initialName: String = existing?.name.orEmpty(),
    initialQuery: String = existing?.query.orEmpty(),
) {
    var name by rememberSaveable(existing?.id, initialName) { mutableStateOf(initialName) }
    var query by rememberSaveable(existing?.id, initialQuery) { mutableStateOf(initialQuery) }

    val parseResult = remember(query) { if (query.isBlank()) null else CuratedFeedQuery.parse(query) }
    val matchCount =
        remember(parseResult, countMatches) {
            (parseResult as? ParseResult.Success)?.let { countMatches(it.expr) }
        }
    val canSave = name.trim().isNotEmpty() && parseResult is ParseResult.Success
    val dialogTitle =
        stringResource(
            if (existing == null) R.string.curated_feed_create_title else R.string.curated_feed_edit_title,
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { paneTitle = dialogTitle },
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.curated_feed_name_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.curated_feed_query_label)) },
                    isError = parseResult is ParseResult.Error,
                    minLines = 1,
                    maxLines = 3,
                )
                QueryValidationStatus(parseResult = parseResult, matchCount = matchCount)
                SuggestionChipRow(
                    heading = stringResource(R.string.curated_feed_operators_label),
                    items = QUICK_INSERT_SNIPPETS,
                    onChipClick = { snippet -> query = CuratedFeedQuery.insertSnippet(query, snippet) },
                )
                if (suggestedSources.isNotEmpty()) {
                    SuggestionChipRow(
                        heading = stringResource(R.string.curated_feed_sources_label),
                        items = suggestedSources,
                        onChipClick = { sourceName ->
                            query = CuratedFeedQuery.insertFieldValue(query, "source", sourceName)
                        },
                    )
                }
                if (suggestedTopics.isNotEmpty()) {
                    SuggestionChipRow(
                        heading = stringResource(R.string.curated_feed_topics_label),
                        items = suggestedTopics,
                        onChipClick = { topic ->
                            query = CuratedFeedQuery.insertFieldValue(query, "topic", topic)
                        },
                    )
                }
                if (existing != null && onRequestDelete != null) {
                    TextButton(onClick = onRequestDelete) {
                        IconDelete(tint = MaterialTheme.colorScheme.error)
                        Text(
                            text = stringResource(R.string.curated_feed_delete_action),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (canSave) {
                        onSave(name.trim(), query.trim())
                        onDismiss()
                    }
                },
                enabled = canSave,
            ) {
                Text(stringResource(R.string.curated_feed_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.curated_feed_cancel))
            }
        },
    )
}

@Composable
private fun QueryValidationStatus(
    parseResult: ParseResult?,
    matchCount: Int?,
) {
    val liveModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (parseResult) {
        null ->
            Text(
                text = stringResource(R.string.curated_feed_query_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = liveModifier,
            )
        is ParseResult.Error ->
            Text(
                text = stringResource(R.string.curated_feed_query_error, parseResult.message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = liveModifier,
            )
        is ParseResult.Success -> {
            val count = matchCount ?: 0
            Text(
                text = pluralStringResource(R.plurals.curated_feed_matches, count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = liveModifier,
            )
        }
    }
}

@Composable
private fun SuggestionChipRow(
    heading: String,
    items: List<String>,
    onChipClick: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = heading,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (item in items) {
                AssistChip(
                    onClick = { onChipClick(item) },
                    label = {
                        Text(
                            text = item,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}
