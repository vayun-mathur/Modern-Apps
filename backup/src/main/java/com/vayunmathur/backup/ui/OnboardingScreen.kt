package com.vayunmathur.backup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.backup.R
import com.vayunmathur.backup.platform.BackupUiState
import com.vayunmathur.backup.ui.components.BackendSection
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text

private enum class SetupMode { NEW, RESTORE }

/** First-run setup: choose a destination and set up or restore the 12-word recovery code. */
@Composable
fun OnboardingScreen(
    state: BackupUiState,
    onPickFolder: () -> Unit,
    onSetWebDav: (String, String, String) -> Unit,
    onGenerate: () -> Unit,
    onConfirmNew: (List<String>) -> Unit,
    onRestoreWithCode: (List<String>) -> Unit,
    onDismissMessages: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.onboarding_title),
        isRefreshing = state.busy,
    ) { padding ->
        // Letterboxed on expanded windows so the form keeps a readable measure.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

                Text(
                    stringResource(R.string.onboarding_recovery_explanation),
                    style = MaterialTheme.typography.bodyMedium,
                )

                BackendSection(
                    settings = state.settings,
                    onPickFolder = onPickFolder,
                    onSetWebDav = onSetWebDav,
                    enabled = !state.busy,
                )

                RecoveryCodeCard(
                    generatedCode = state.generatedCode,
                    busy = state.busy,
                    onGenerate = onGenerate,
                    onConfirmNew = onConfirmNew,
                    onRestoreWithCode = onRestoreWithCode,
                    onInteract = onDismissMessages,
                )
            }
        }
    }
}

@Composable
private fun RecoveryCodeCard(
    generatedCode: List<String>,
    busy: Boolean,
    onGenerate: () -> Unit,
    onConfirmNew: (List<String>) -> Unit,
    onRestoreWithCode: (List<String>) -> Unit,
    onInteract: () -> Unit,
) {
    var mode by remember { mutableStateOf(SetupMode.NEW) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.recovery_code_title), style = MaterialTheme.typography.titleMedium)

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = mode == SetupMode.NEW,
                    enabled = !busy,
                    onClick = {
                        mode = SetupMode.NEW
                        onInteract()
                    },
                    label = {
                        Text(
                            stringResource(R.string.recovery_new_backup),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                FilterChip(
                    selected = mode == SetupMode.RESTORE,
                    enabled = !busy,
                    onClick = {
                        mode = SetupMode.RESTORE
                        onInteract()
                    },
                    label = {
                        Text(
                            stringResource(R.string.recovery_restore_existing),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }

            when (mode) {
                SetupMode.NEW -> NewCodeSection(generatedCode, busy, onGenerate, onConfirmNew, onInteract)
                SetupMode.RESTORE -> RestoreCodeSection(busy, onRestoreWithCode, onInteract)
            }
        }
    }
}

@Composable
private fun NewCodeSection(
    generatedCode: List<String>,
    busy: Boolean,
    onGenerate: () -> Unit,
    onConfirmNew: (List<String>) -> Unit,
    onInteract: () -> Unit,
) {
    if (generatedCode.isEmpty()) {
        Button(
            onClick = {
                onInteract()
                onGenerate()
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.recovery_generate)) }
        return
    }
    val numbered = generatedCode
        .mapIndexed { i, w -> stringResource(R.string.recovery_word_numbered, i + 1, w) }
        .joinToString("\n")
    SelectionContainer {
        Text(
            numbered,
            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Button(
        onClick = { onConfirmNew(generatedCode) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.recovery_confirm_saved)) }
}

@Composable
private fun RestoreCodeSection(
    busy: Boolean,
    onRestoreWithCode: (List<String>) -> Unit,
    onInteract: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    fun submit() {
        val trimmed = text.trim()
        if (!busy && trimmed.isNotEmpty()) {
            onRestoreWithCode(trimmed.split(Regex("\\s+")))
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onInteract()
        },
        enabled = !busy,
        label = { Text(stringResource(R.string.recovery_enter_code)) },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
    )
    Button(
        onClick = { submit() },
        enabled = !busy && text.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.recovery_restore_with_code)) }
}
