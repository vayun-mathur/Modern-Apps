package com.vayunmathur.backup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.backup.R
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.platform.BackupUiState
import com.vayunmathur.backup.ui.components.BackendSection
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth

private enum class SetupMode { NEW, RESTORE }

private val EXPANDED_ONBOARDING_MAX_WIDTH = 1120.dp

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
    initialRestoreMode: Boolean = false,
    initialScroll: Int = 0,
) {
    val isExpanded = isExpandedWidth()
    val currentPickFolder by rememberUpdatedState(onPickFolder)
    val currentSetWebDav by rememberUpdatedState(onSetWebDav)
    val currentGenerate by rememberUpdatedState(onGenerate)
    val currentConfirmNew by rememberUpdatedState(onConfirmNew)
    val currentRestoreWithCode by rememberUpdatedState(onRestoreWithCode)
    val currentDismissMessages by rememberUpdatedState(onDismissMessages)

    // Movable panes preserve in-progress form text and setup mode across live fold/unfold
    // transitions between single-column and two-column layouts.
    val backendPane = remember {
        movableContentOf { settings: BackupSettings, enabled: Boolean ->
            BackendSection(
                settings = settings,
                onPickFolder = { currentPickFolder() },
                onSetWebDav = { u, user, p -> currentSetWebDav(u, user, p) },
                enabled = enabled,
            )
        }
    }
    val recoveryPane = remember(initialRestoreMode) {
        movableContentOf { generatedCode: List<String>, busy: Boolean ->
            RecoveryCodeCard(
                generatedCode = generatedCode,
                busy = busy,
                onGenerate = { currentGenerate() },
                onConfirmNew = { currentConfirmNew(it) },
                onRestoreWithCode = { currentRestoreWithCode(it) },
                onInteract = { currentDismissMessages() },
                initialRestoreMode = initialRestoreMode,
            )
        }
    }

    AppScaffold(
        title = stringResource(R.string.onboarding_title),
        isRefreshing = state.busy,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (isExpanded) EXPANDED_ONBOARDING_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState(initialScroll)),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                state.error?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
                state.message?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Text(
                    stringResource(R.string.onboarding_recovery_explanation),
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (isExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            backendPane(state.settings, !state.busy)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            recoveryPane(state.generatedCode, state.busy)
                        }
                    }
                } else {
                    backendPane(state.settings, !state.busy)
                    recoveryPane(state.generatedCode, state.busy)
                }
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
    initialRestoreMode: Boolean = false,
) {
    var mode by rememberSaveable {
        mutableStateOf(if (initialRestoreMode) SetupMode.RESTORE else SetupMode.NEW)
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.recovery_code_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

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
    var text by rememberSaveable { mutableStateOf("") }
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
