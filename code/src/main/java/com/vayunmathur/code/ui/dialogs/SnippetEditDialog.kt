package com.vayunmathur.code.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/**
 * Add/edit form for one user snippet. The language picker is dialog-local
 * sub-state of this dialog (a second choice list over the form), so it stays
 * inside this definition rather than becoming its own destination.
 */
@Composable
fun SnippetEditDialog(
    initial: UserSnippet?,
    onSave: (UserSnippet) -> Unit,
    onDismiss: () -> Unit,
) {
    var trigger by rememberSaveable(initial?.trigger, initial?.template, initial?.languageId) {
        mutableStateOf(initial?.trigger ?: "")
    }
    var template by rememberSaveable(initial?.trigger, initial?.template, initial?.languageId) {
        mutableStateOf(initial?.template ?: "")
    }
    var languageId by rememberSaveable(initial?.trigger, initial?.template, initial?.languageId) {
        mutableStateOf(initial?.languageId)
    }
    var showLanguage by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (initial == null) R.string.add_snippet else R.string.edit_snippet))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = trigger,
                    onValueChange = { trigger = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.snippet_trigger)) },
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = template,
                    onValueChange = { template = it },
                    label = { Text(stringResource(R.string.snippet_template)) },
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.snippet_caret_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { showLanguage = true }
                            .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.language) + ": ")
                    Text(
                        languageLabel(languageId),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(UserSnippet(trigger.trim(), template, languageId)) },
                enabled = trigger.isNotBlank(),
            ) { Text(stringResource(UiR.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )

    if (showLanguage) {
        LanguageChoiceDialog(
            selected = languageId,
            onSelect = { languageId = it },
            onDismiss = { showLanguage = false },
        )
    }
}

/** Single-choice dialog over "All languages" plus every [Language]; value is the language name or null. */
@Composable
private fun LanguageChoiceDialog(
    selected: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val options: List<Pair<String?, String>> =
        listOf(null to stringResource(R.string.all_languages)) + Language.entries.map { it.name to it.label }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                itemsIndexed(options) { _, (value, label) ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    onSelect(value)
                                    onDismiss()
                                }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected == value,
                            onClick = {
                                onSelect(value)
                                onDismiss()
                            },
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.close)) }
        },
    )
}

@Composable
private fun languageLabel(languageId: String?): String =
    if (languageId == null) {
        stringResource(R.string.all_languages)
    } else {
        Language.entries.firstOrNull { it.name == languageId }?.label ?: languageId
    }
