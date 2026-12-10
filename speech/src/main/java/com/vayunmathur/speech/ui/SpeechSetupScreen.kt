package com.vayunmathur.speech.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.speech.R

/**
 * The setup screen, with no dependency on the device so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 *
 * The two test cards below build a SpeechRecognizer / TextToSpeech only when their button is
 * pressed, never during composition, so they render unchanged under Layoutlib.
 *
 * Keeps the `Column(.padding(padding).verticalScroll)` structure without a
 * TopAppBar per fix 91ecb8f5b — titles-only cards, via AppScaffold with an empty top bar.
 */
@Composable
fun SpeechSetupScreen(state: SpeechSetupUiState, actions: SpeechSetupActions) {
    AppScaffold(topBar = {}) { padding ->
        // Letterboxed on expanded windows so the setup cards keep a readable measure.
        // This screen deliberately has no top bar (titles-only cards).
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BrokenInstallCard(state)
                MicStep(state, actions)
                RecognizerStep(state, actions)
                TestSection(enabled = state.hasMic)
                TtsStep(state, actions)
                TtsTestSection(
                    enabled = state.ttsModelReady,
                    languages = state.ttsVoices,
                    currentLang = state.currentTestLang,
                )
            }
        }
    }
}

@Composable
private fun BrokenInstallCard(state: SpeechSetupUiState) {
    // Only when something is actually wrong. Both models ship in the APK, so there is no step
    // for the user to complete here — either the assets are readable or the install is broken.
    // They were two permanently-ticked "steps" until the assets stopped being downloads.
    if (!state.modelReady || !state.ttsModelReady) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.broken_install_title),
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
private fun MicStep(state: SpeechSetupUiState, actions: SpeechSetupActions) {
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
private fun RecognizerStep(state: SpeechSetupUiState, actions: SpeechSetupActions) {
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
private fun TtsStep(state: SpeechSetupUiState, actions: SpeechSetupActions) {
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "$index. $title" + if (done) "  ✓" else "",
                fontWeight = FontWeight.Bold,
                color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            action()
        }
    }
}

@Composable
private fun TestSection(enabled: Boolean) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val recognizer = remember { mutableStateOf<SpeechRecognizer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            recognizer.value?.destroy()
            recognizer.value = null
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.try_it),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                enabled = enabled,
                onClick = {
                    startRecognitionTest(
                        context = context,
                        recognizer = recognizer,
                        onStatus = { message, error ->
                            status = message
                            isError = error
                        },
                        onResult = { result = it },
                    )
                },
            ) {
                Text(
                    stringResource(R.string.test_microphone),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (status.isNotBlank()) {
                Text(
                    status,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (result.isNotBlank()) Text(stringResource(R.string.heard, result))
        }
    }
}

private fun startRecognitionTest(
    context: Context,
    recognizer: MutableState<SpeechRecognizer?>,
    onStatus: (String, Boolean) -> Unit,
    onResult: (String) -> Unit,
) {
    recognizer.value?.destroy()
    recognizer.value = null
    if (!SpeechRecognizer.isRecognitionAvailable(context)) {
        onStatus(context.getString(R.string.status_no_recognizer), true)
        return
    }
    onResult("")
    onStatus(context.getString(R.string.status_listening), false)
    val sr = SpeechRecognizer.createSpeechRecognizer(context)
    recognizer.value = sr
    sr.setRecognitionListener(object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            if (recognizer.value === sr) {
                onStatus(context.getString(R.string.status_transcribing), false)
            }
        }
        override fun onError(error: Int) {
            if (recognizer.value === sr) {
                recognizer.value = null
                onStatus(recognitionErrorText(context, error), true)
            }
            sr.destroy()
        }
        override fun onResults(results: Bundle?) {
            if (recognizer.value === sr) {
                recognizer.value = null
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                onResult(heard)
                if (heard.isBlank()) {
                    onStatus(context.getString(R.string.status_no_speech), true)
                } else {
                    onStatus("", false)
                }
            }
            sr.destroy()
        }
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    })
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    }
    sr.startListening(intent)
}

private fun recognitionErrorText(context: Context, error: Int): String = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH,
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
    -> context.getString(R.string.status_no_speech)
    SpeechRecognizer.ERROR_AUDIO -> context.getString(R.string.status_audio_error)
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> context.getString(R.string.status_recognizer_busy)
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
        context.getString(R.string.status_mic_permission_needed)
    else -> context.getString(R.string.status_error, error)
}
