package com.vayunmathur.speech

import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.speech.ui.SpeechSetupActions
import com.vayunmathur.speech.ui.SpeechSetupScreen
import com.vayunmathur.speech.ui.SpeechSetupUiState
import com.vayunmathur.speech.ui.TtsVoiceUiState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val SAMPLE_TRANSCRIPT = "Hello, this voice runs entirely on this device."

/**
 * Translation-context screenshot previews (`group = "translate"`) covering every non-store UI
 * state and status/result/snackbar string in `:speech` so
 * `metadata_data/photos/speech/strings.json` gives translators exact red-box bounding rects.
 */
class TranslatePreviews {
    private val sampleVoices =
        listOf(
            TtsVoiceUiState("en", "en-US", "English", "English"),
            TtsVoiceUiState("de", "de-DE", "Deutsch", "German"),
            TtsVoiceUiState("fr", "fr-FR", "Français", "French"),
        )
    private val snackbarPadding = 16.dp
    private val readyState =
        SpeechSetupUiState(
            modelReady = true,
            hasMic = true,
            isRecognizerDefault = true,
            ttsModelReady = true,
            isTtsDefault = true,
            ttsVoices = sampleVoices,
            currentTestLang = "en",
        )

    @PreviewTest
    @Preview(name = "90-listening-and-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ListeningAndLoading() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttStatus = stringResource(R.string.status_listening),
                    initialTtsStatus = stringResource(R.string.status_loading),
                ),
        )
    }

    @PreviewTest
    @Preview(name = "91-transcribing-and-engine-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91TranscribingAndEngineFailed() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttStatus = stringResource(R.string.status_transcribing),
                    initialTtsStatus = stringResource(R.string.status_engine_failed),
                    initialTtsIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "92-heard-and-speak-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92HeardAndSpeakFailed() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttResult = SAMPLE_TRANSCRIPT,
                    initialTtsStatus = stringResource(R.string.status_tts_speak_failed),
                    initialTtsIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(
        name = "93-no-recognizer-and-voices-unavailable",
        device = PHONE,
        group = "translate",
        showSystemUi = true,
    )
    @Composable
    fun Preview93NoRecognizerAndVoicesUnavailable() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    isRecognizerDefault = false,
                    ttsVoices = emptyList(),
                    initialSttStatus = stringResource(R.string.status_no_recognizer),
                    initialSttIsError = true,
                    initialTtsStatus = stringResource(R.string.status_voices_unavailable),
                    initialTtsIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "94-no-speech", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94NoSpeech() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttStatus = stringResource(R.string.status_no_speech),
                    initialSttIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "95-audio-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95AudioError() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttStatus = stringResource(R.string.status_audio_error),
                    initialSttIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "96-recognizer-busy", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96RecognizerBusy() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttStatus = stringResource(R.string.status_recognizer_busy),
                    initialSttIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "97-mic-permission-needed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97MicPermissionNeeded() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    hasMic = false,
                    initialSttStatus = stringResource(R.string.status_mic_permission_needed),
                    initialSttIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "98-recognizer-error-code", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98RecognizerErrorCode() {
        ReadySetupPreview(
            state =
                readyState.copy(
                    initialSttStatus = stringResource(R.string.status_error, SpeechRecognizer.ERROR_CLIENT),
                    initialSttIsError = true,
                ),
        )
    }

    @PreviewTest
    @Preview(
        name = "99-recognizer-failed-and-settings-snackbar",
        device = PHONE,
        group = "translate",
        showSystemUi = true,
    )
    @Composable
    fun Preview99RecognizerFailedAndSettingsSnackbar() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                SpeechSetupScreen(
                    state =
                        readyState.copy(
                            initialSttStatus = stringResource(R.string.status_recognizer_failed),
                            initialSttIsError = true,
                        ),
                    actions = SpeechSetupActions.Noop,
                )
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(snackbarPadding),
                ) {
                    Text(stringResource(R.string.status_settings_unavailable))
                }
            }
        }
    }

    @Composable
    private fun ReadySetupPreview(state: SpeechSetupUiState) {
        DynamicTheme(darkTheme = true) {
            SpeechSetupScreen(
                state = state,
                actions = SpeechSetupActions.Noop,
            )
        }
    }
}
