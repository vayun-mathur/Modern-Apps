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
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.WakeWordState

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
                modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
            )
        }
        item {
            Text(
                text = stringResource(R.string.system_prompt_additional_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            OutlinedTextField(
                value = state.systemPrompt,
                onValueChange = { actions.setSystemPrompt(it) },
                placeholder = {
                    Text(stringResource(R.string.system_prompt_additional_placeholder))
                },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = systemPromptTitle },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                minLines = 3,
                maxLines = 10,
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = { actions.resetSystemPrompt() },
                    enabled = state.systemPrompt.isNotBlank(),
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
        item {
            Text(
                text = stringResource(R.string.wake_word_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.wake_word_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 16.dp),
                )
                Switch(
                    checked = state.wakeWordEnabled,
                    onCheckedChange = { actions.setWakeWordEnabled(it) },
                )
            }
        }
        item {
            Text(
                text = stringResource(
                    when (state.wakeWordState) {
                        WakeWordState.DISABLED -> R.string.wake_word_state_disabled
                        WakeWordState.STARTING -> R.string.wake_word_state_starting
                        WakeWordState.LISTENING -> R.string.wake_word_state_listening
                        WakeWordState.PAUSED -> R.string.wake_word_state_paused
                        WakeWordState.HARDWARE_UNAVAILABLE -> R.string.wake_word_state_hardware_unavailable
                        WakeWordState.KEYPHRASE_UNSUPPORTED -> R.string.wake_word_state_unsupported
                        WakeWordState.NEEDS_ENROLLMENT -> R.string.wake_word_state_needs_enrollment
                        WakeWordState.ERROR -> R.string.wake_word_state_error
                        WakeWordState.PERMISSION_DENIED -> R.string.wake_word_state_permission_denied
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.wakeWordState == WakeWordState.NEEDS_ENROLLMENT) {
            item {
                TextButton(onClick = { actions.enrollWakeWord() }) {
                    Text(stringResource(R.string.wake_word_enroll))
                }
            }
        }
    }
}
