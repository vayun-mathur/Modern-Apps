package com.vayunmathur.speech.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SnackbarHost
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.LocalSnackbarHostState
import com.vayunmathur.speech.R

private val EXPANDED_LAYOUT_MAX_WIDTH = 1040.dp

/**
 * The setup screen, with no dependency on the device so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 *
 * The two test cards below build a SpeechRecognizer / TextToSpeech only when their button is
 * pressed, never during composition, so they render unchanged under Layoutlib.
 *
 * On expanded windows (840dp+ tablets, unfolded foldables, desktop) the checklist steps and live
 * test bench render side by side in two balanced columns; compact and medium windows use a single
 * column constrained by [DesktopMaxWidthContainer].
 */
@Composable
fun SpeechSetupScreen(
    state: SpeechSetupUiState,
    actions: SpeechSetupActions,
) {
    val snackbarHostState = LocalSnackbarHostState.current
    val expanded = isExpandedWidth()
    val languageCodes = remember(state.ttsVoices) { state.ttsVoices.map { it.code } }

    // Hoist test UI state above the width-class branch so crossing Compact <-> Expanded
    // (folding/unfolding or rotating) preserves the selected language, transcript, and status.
    var sttStatus by remember { mutableStateOf(state.initialSttStatus) }
    var sttIsError by remember { mutableStateOf(state.initialSttIsError) }
    var sttResult by rememberSaveable { mutableStateOf(state.initialSttResult) }
    var ttsStatus by remember { mutableStateOf(state.initialTtsStatus) }
    var ttsIsError by remember { mutableStateOf(state.initialTtsIsError) }
    var selectedTtsCode by rememberSaveable(state.currentTestLang, languageCodes) {
        mutableStateOf(
            if (state.ttsVoices.any { it.code == state.currentTestLang }) {
                state.currentTestLang
            } else {
                state.ttsVoices.firstOrNull()?.code ?: DEFAULT_TTS_CODE
            },
        )
    }

    val onSttStatus: (String, Boolean) -> Unit = { message, error ->
        sttStatus = message
        sttIsError = error
    }
    val onTtsStatus: (String, Boolean) -> Unit = { message, error ->
        ttsStatus = message
        ttsIsError = error
    }

    AppScaffold(
        topBar = {},
        snackbarHost =
            snackbarHostState?.let { host ->
                {
                    SnackbarHost(
                        hostState = host,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            },
    ) { padding ->
        // Letterboxed on wide windows so setup cards keep a readable measure; expanded windows
        // arrange setup steps and live test cards side by side in two columns.
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (expanded) EXPANDED_LAYOUT_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BrokenInstallCard(state)
                if (expanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            MicStep(state, actions)
                            RecognizerStep(state, actions)
                            TtsStep(state, actions)
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            SttTestSection(
                                enabled = state.hasMic,
                                status = sttStatus,
                                isError = sttIsError,
                                result = sttResult,
                                onStatus = onSttStatus,
                                onResult = { sttResult = it },
                            )
                            TtsTestSection(
                                enabled = state.ttsModelReady,
                                languages = state.ttsVoices,
                                selectedCode = selectedTtsCode,
                                onSelect = { selectedTtsCode = it },
                                status = ttsStatus,
                                isError = ttsIsError,
                                onStatus = onTtsStatus,
                            )
                        }
                    }
                } else {
                    MicStep(state, actions)
                    RecognizerStep(state, actions)
                    SttTestSection(
                        enabled = state.hasMic,
                        status = sttStatus,
                        isError = sttIsError,
                        result = sttResult,
                        onStatus = onSttStatus,
                        onResult = { sttResult = it },
                    )
                    TtsStep(state, actions)
                    TtsTestSection(
                        enabled = state.ttsModelReady,
                        languages = state.ttsVoices,
                        selectedCode = selectedTtsCode,
                        onSelect = { selectedTtsCode = it },
                        status = ttsStatus,
                        isError = ttsIsError,
                        onStatus = onTtsStatus,
                    )
                }
            }
        }
    }
}

@Composable
private fun BrokenInstallCard(state: SpeechSetupUiState) {
    if (!state.modelReady || !state.ttsModelReady) {
        Card(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Assertive },
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.broken_install_title),
                    modifier = Modifier.semantics { heading() },
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.broken_install_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun MicStep(
    state: SpeechSetupUiState,
    actions: SpeechSetupActions,
) {
    StepCard(
        index = 1,
        title = stringResource(R.string.step_microphone_access),
        done = state.hasMic,
    ) {
        if (!state.hasMic) {
            Button(onClick = actions::requestMicPermission) {
                Text(
                    stringResource(R.string.grant_microphone),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RecognizerStep(
    state: SpeechSetupUiState,
    actions: SpeechSetupActions,
) {
    StepCard(
        index = 2,
        title = stringResource(R.string.step_set_recognizer),
        done = state.isRecognizerDefault,
    ) {
        OutlinedButton(onClick = actions::openVoiceInputSettings) {
            Text(
                stringResource(R.string.open_voice_input_settings),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TtsStep(
    state: SpeechSetupUiState,
    actions: SpeechSetupActions,
) {
    StepCard(
        index = 3,
        title = stringResource(R.string.step_set_tts),
        done = state.isTtsDefault,
    ) {
        OutlinedButton(onClick = actions::openTtsSettings) {
            Text(
                stringResource(R.string.open_text_to_speech_settings),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StepCard(
    index: Int,
    title: String,
    done: Boolean,
    action: @Composable () -> Unit,
) {
    val stepStateLabel =
        stringResource(if (done) R.string.step_status_done else R.string.step_status_pending)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "$index. $title" + if (done) "  ✓" else "",
                modifier =
                    Modifier.semantics {
                        heading()
                        stateDescription = stepStateLabel
                    },
                fontWeight = FontWeight.Bold,
                color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            action()
        }
    }
}
