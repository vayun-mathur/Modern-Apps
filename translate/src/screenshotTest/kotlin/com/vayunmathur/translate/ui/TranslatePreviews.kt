package com.vayunmathur.translate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.translate.R
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.platform.HistoryActions
import com.vayunmathur.translate.platform.HistoryUiState
import com.vayunmathur.translate.platform.LanguagePickerActions
import com.vayunmathur.translate.platform.LanguagePickerUiState
import com.vayunmathur.translate.platform.MicState
import com.vayunmathur.translate.platform.TextTranslateActions
import com.vayunmathur.translate.platform.TextTranslateUiState
import com.vayunmathur.translate.platform.TranslatorLoadState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store screenshot captures (`group = "translate"`) for `:translate` so every
 * visible translatable string gets an exact red-box entry in
 * `metadata_data/photos/translate/strings.json` without cluttering F-Droid store listings.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "900-text-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview900TextLoading() {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "en",
                        targetLang = "es",
                        translationAvailable = false,
                        translatorLoadState = TranslatorLoadState.Loading,
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "901-text-load-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901TextLoadFailed() {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "en",
                        targetLang = "es",
                        translationAvailable = false,
                        translatorLoadState = TranslatorLoadState.Failed,
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "902-text-saved-transcribing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902TextSavedTranscribing() {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "en",
                        targetLang = "es",
                        translationAvailable = true,
                        inputText = "Where is the nearest train station?",
                        outputText = "¿Dónde está la estación de tren más cercana?",
                        isFavorite = true,
                        canSave = true,
                        micState = MicState.TRANSCRIBING,
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "903-language-picker-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903LanguagePickerEmpty() {
        DynamicTheme(darkTheme = true) {
            LanguagePickerScreen(
                state =
                    LanguagePickerUiState(
                        forSource = false,
                        selectedCode = "es",
                        query = "klingon",
                    ),
                actions = LanguagePickerActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "904-history-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904HistoryEmpty() {
        DynamicTheme(darkTheme = true) {
            HistoryScreen(
                state = HistoryUiState(records = emptyList()),
                actions = HistoryActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "905-camera-model-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905CameraModelMissing() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color(0xFF202124))) {
                CameraOverlay(
                    overlays =
                        listOf(
                            OverlayBox(
                                corners =
                                    listOf(
                                        Offset(90f, 640f),
                                        Offset(990f, 640f),
                                        Offset(990f, 770f),
                                        Offset(90f, 770f),
                                    ),
                                text = "Nearest station",
                            ),
                        ),
                    translations = emptyMap(),
                    translationAvailable = false,
                    frameW = 1080,
                    frameH = 2340,
                    viewW = 1080,
                    viewH = 2340,
                    sourceLang = "en",
                    targetLang = "es",
                    paused = false,
                    onTogglePaused = {},
                    torchOn = false,
                    onToggleTorch = {},
                    onBack = {},
                    onOpenLanguagePicker = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "906-image-load-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview906ImageLoadFailed() {
        DynamicTheme(darkTheme = true) {
            ImageTranslateFailedStage(onBack = {}, onPickAnother = {})
        }
    }

    @PreviewTest
    @Preview(name = "907-image-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview907ImageLoading() {
        DynamicTheme(darkTheme = true) {
            ImageTranslateLoadingStage(onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "908-snackbar-no-voice", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908SnackbarNoVoice() {
        TextScreenWithSnackbar(
            targetLang = "ja",
            inputText = "Where is the nearest train station?",
            outputText = "最寄りの駅はどこですか？",
            message = stringResource(R.string.no_voice_installed, Languages.byCode("ja").englishName),
            actionLabel = stringResource(R.string.install_voice),
        )
    }

    @PreviewTest
    @Preview(name = "909-snackbar-translation-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview909SnackbarTranslationFailed() {
        TextScreenWithSnackbar(
            inputText = "Where is the nearest train station?",
            outputText = "",
            message = stringResource(R.string.translation_failed),
        )
    }

    @PreviewTest
    @Preview(name = "910-snackbar-no-voice-installer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910SnackbarNoVoiceInstaller() {
        TextScreenWithSnackbar(
            targetLang = "ja",
            inputText = "Where is the nearest train station?",
            outputText = "最寄りの駅はどこですか？",
            message = stringResource(R.string.no_voice_installer),
        )
    }

    @PreviewTest
    @Preview(name = "911-snackbar-image-too-large", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911SnackbarImageTooLarge() {
        TextScreenWithSnackbar(
            message = stringResource(R.string.shared_image_too_large),
        )
    }

    @PreviewTest
    @Preview(name = "912-snackbar-no-image-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912SnackbarNoImagePicker() {
        TextScreenWithSnackbar(
            message = stringResource(R.string.no_image_picker),
        )
    }

    @PreviewTest
    @Preview(name = "913-speech-mic-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913SpeechMicPermission() {
        SpeechErrorPreview(stringResource(R.string.mic_permission_required))
    }

    @PreviewTest
    @Preview(name = "914-speech-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914SpeechUnavailable() {
        SpeechErrorPreview(stringResource(R.string.speech_unavailable))
    }

    @PreviewTest
    @Preview(name = "915-speech-start-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915SpeechStartFailed() {
        SpeechErrorPreview(stringResource(R.string.speech_start_failed))
    }

    @PreviewTest
    @Preview(name = "916-speech-error-audio", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916SpeechErrorAudio() {
        SpeechErrorPreview(stringResource(R.string.speech_error_audio))
    }

    @PreviewTest
    @Preview(name = "917-speech-error-client", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917SpeechErrorClient() {
        SpeechErrorPreview(stringResource(R.string.speech_error_client))
    }

    @PreviewTest
    @Preview(name = "918-speech-error-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918SpeechErrorPermission() {
        SpeechErrorPreview(stringResource(R.string.speech_error_permission))
    }

    @PreviewTest
    @Preview(name = "919-speech-error-network", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919SpeechErrorNetwork() {
        SpeechErrorPreview(stringResource(R.string.speech_error_network))
    }

    @PreviewTest
    @Preview(name = "920-speech-error-network-timeout", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920SpeechErrorNetworkTimeout() {
        SpeechErrorPreview(stringResource(R.string.speech_error_network_timeout))
    }

    @PreviewTest
    @Preview(name = "921-speech-error-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview921SpeechErrorNoMatch() {
        SpeechErrorPreview(stringResource(R.string.speech_error_no_match))
    }

    @PreviewTest
    @Preview(name = "922-speech-error-busy", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922SpeechErrorBusy() {
        SpeechErrorPreview(stringResource(R.string.speech_error_busy))
    }

    @PreviewTest
    @Preview(name = "923-speech-error-server", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923SpeechErrorServer() {
        SpeechErrorPreview(stringResource(R.string.speech_error_server))
    }

    @PreviewTest
    @Preview(name = "924-speech-error-timeout", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview924SpeechErrorTimeout() {
        SpeechErrorPreview(stringResource(R.string.speech_error_timeout))
    }

    @PreviewTest
    @Preview(name = "925-speech-error-generic", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview925SpeechErrorGeneric() {
        SpeechErrorPreview(stringResource(R.string.speech_error_generic))
    }

    @Composable
    private fun SpeechErrorPreview(error: String) {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "en",
                        targetLang = "es",
                        translationAvailable = true,
                        speechError = error,
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @Composable
    private fun TextScreenWithSnackbar(
        message: String,
        targetLang: String = "es",
        inputText: String = "",
        outputText: String = "",
        actionLabel: String? = null,
    ) {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                TextTranslateScreen(
                    state =
                        TextTranslateUiState(
                            sourceLang = "en",
                            targetLang = targetLang,
                            translationAvailable = true,
                            inputText = inputText,
                            outputText = outputText,
                        ),
                    actions = TextTranslateActions.Noop,
                )
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 16.dp, end = 16.dp, bottom = 88.dp),
                    action =
                        actionLabel?.let { label ->
                            {
                                TextButton(onClick = {}) {
                                    Text(label)
                                }
                            }
                        },
                ) {
                    Text(message)
                }
            }
        }
    }
}
