package com.vayunmathur.openassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.util.InferenceService

/**
 * The memories screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
) {
    val memories = state.memories
    val systemPromptTitle = stringResource(R.string.system_prompt)

    DetailLazyColumn(
        title = stringResource(R.string.settings_title),
        onNavigateBack = { actions.back() },
    ) {
        item {
            Text(
                text = systemPromptTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
        }
        item {
            OutlinedTextField(
                value = state.systemPrompt,
                onValueChange = { actions.setSystemPrompt(it) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = systemPromptTitle },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                minLines = 5,
                maxLines = 12,
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = { actions.resetSystemPrompt() },
                    enabled = state.systemPrompt != InferenceService.DEFAULT_SYSTEM_PROMPT,
                ) {
                    Text(
                        stringResource(R.string.reset_to_default),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        item {
            Text(
                text = stringResource(R.string.memories),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
            )
        }
        if (memories.isEmpty()) {
            item {
                Text(stringResource(R.string.no_memories_yet), style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            items(memories, key = { it.id }) { memory ->
                MemoryItem(memory, onDelete = { actions.deleteMemory(memory) })
            }
        }
    }
}
