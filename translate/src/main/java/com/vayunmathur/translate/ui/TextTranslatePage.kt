package com.vayunmathur.translate.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.translate.R
import com.vayunmathur.translate.data.TranslationRecord
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.platform.AndroidSpeechRecognizer
import com.vayunmathur.translate.platform.MicState
import com.vayunmathur.translate.platform.SpeechRecognizerEngine
import com.vayunmathur.translate.platform.TextTranslateActions
import com.vayunmathur.translate.platform.TextTranslateUiState
import com.vayunmathur.translate.platform.TranslateViewModel
import kotlinx.coroutines.delay

/** Debounce window for live translation as the user types (ms). */
private const val TRANSLATE_DEBOUNCE_MS = 400L
private const val TEXT_TRANSLATE_TAG = "TextTranslate"

/**
 * Binds [TranslateViewModel] to the stateless [TextTranslateScreen].
 *
 * Everything a `@Preview` cannot supply lives here: the speech recognizer, the microphone
 * permission launcher, the clipboard, and the debounced call into the translation engine.
 */
@Composable
fun TextTranslatePage(
    viewModel: TranslateViewModel,
    initialText: String,
    reuseRequest: TranslationRecord?,
    onReuseConsumed: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenImage: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenLanguagePicker: (Boolean) -> Unit,
    incomingText: String? = null,
    onIncomingTextConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val messenger = rememberMessenger()

    val sourceLang by viewModel.sourceLang.collectAsState()
    val targetLang by viewModel.targetLang.collectAsState()
    val translationAvailable by viewModel.translationAvailable.collectAsState()
    val translatorLoadState by viewModel.translatorLoadState.collectAsState()
    val history by viewModel.history.collectAsState()

    // Re-attempt on entry: this page only composes after the model-download
    // gate has passed, while the ViewModel's init attempt ran before it.
    LaunchedEffect(Unit) { viewModel.loadTranslator() }

    var inputText by rememberSaveable { mutableStateOf(initialText) }
    var outputText by rememberSaveable { mutableStateOf("") }
    var isTranslating by remember { mutableStateOf(false) }

    // Provenance of the displayed output so swap only promotes a current result.
    var outputInput by rememberSaveable { mutableStateOf<String?>(null) }
    var outputSource by rememberSaveable { mutableStateOf<String?>(null) }
    var outputTarget by rememberSaveable { mutableStateOf<String?>(null) }

    // New ACTION_PROCESS_TEXT delivered to a running instance.
    LaunchedEffect(incomingText) {
        val text = incomingText ?: return@LaunchedEffect
        inputText = text
        outputText = ""
        outputInput = null
        outputSource = null
        outputTarget = null
        onIncomingTextConsumed()
    }

    // A history row tapped for reuse: load its text + pair once, then clear the request.
    LaunchedEffect(reuseRequest) {
        val record = reuseRequest ?: return@LaunchedEffect
        viewModel.setSource(record.sourceLang)
        viewModel.setTarget(record.targetLang)
        inputText = record.sourceText
        outputText = record.translatedText
        outputInput = record.sourceText
        outputSource = record.sourceLang
        outputTarget = record.targetLang
        onReuseConsumed()
    }

    // --- Live speech-to-text engine ---
    val speech: SpeechRecognizerEngine = remember(context) { AndroidSpeechRecognizer(context) }
    var micState by remember { mutableStateOf(MicState.IDLE) }
    var speechError by remember { mutableStateOf<String?>(null) }

    // Release active mic capture and TTS playback on backgrounding or navigation away.
    DisposableEffect(lifecycleOwner, speech, viewModel) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    if (micState != MicState.IDLE) {
                        speech.cancel()
                        micState = MicState.IDLE
                    }
                    viewModel.stopSpeaking()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopSpeaking()
            speech.destroy()
        }
    }

    fun startListening() {
        speechError = null
        micState = MicState.LISTENING
        speech.start(
            languageCode = sourceLang,
            onPartial = { inputText = it },
            onFinal = {
                if (it.isNotBlank()) inputText = it
                micState = MicState.IDLE
            },
            onError = {
                speechError = it
                micState = MicState.IDLE
            },
            onEndOfSpeech = { if (micState == MicState.LISTENING) micState = MicState.TRANSCRIBING },
        )
    }

    val micPermissionRequired = stringResource(R.string.mic_permission_required)
    val translationFailedMessage = stringResource(R.string.translation_failed)
    val noVoiceInstallerMessage = stringResource(R.string.no_voice_installer)
    val micPermission =
        rememberPermissionRequest(
            Manifest.permission.RECORD_AUDIO,
        ) { granted ->
            if (granted) startListening() else speechError = micPermissionRequired
        }

    // Live, debounced translation as input / language selection changes.
    LaunchedEffect(inputText, sourceLang, targetLang, translationAvailable) {
        val requestedInput = inputText
        val requestedSource = sourceLang
        val requestedTarget = targetLang
        if (requestedInput.isBlank()) {
            outputText = ""
            outputInput = null
            outputSource = null
            outputTarget = null
            isTranslating = false
            return@LaunchedEffect
        }
        if (!translationAvailable) return@LaunchedEffect
        delay(TRANSLATE_DEBOUNCE_MS)
        isTranslating = true
        val rawTranslated =
            try {
                viewModel.translate(requestedInput)
            } finally {
                isTranslating = false
            }
        if (rawTranslated == null) {
            outputText = ""
            outputInput = null
            outputSource = null
            outputTarget = null
            messenger.show(translationFailedMessage)
            return@LaunchedEffect
        }
        outputText = rawTranslated
        if (rawTranslated.isNotBlank()) {
            outputInput = requestedInput
            outputSource = requestedSource
            outputTarget = requestedTarget
            viewModel.recordHistory(requestedInput, rawTranslated, requestedSource, requestedTarget)
        } else {
            outputInput = null
            outputSource = null
            outputTarget = null
        }
    }

    val favoriteRecord =
        history.firstOrNull {
            it.sourceText == inputText && it.sourceLang == sourceLang && it.targetLang == targetLang
        }

    val missingVoiceMessage =
        stringResource(
            R.string.no_voice_installed,
            Languages.byCode(targetLang).englishName,
        )
    val installLabel = stringResource(R.string.install_voice)
    val pickImage = rememberImagePickerLauncher(onPicked = onOpenImage)

    TextTranslateScreen(
        state =
            TextTranslateUiState(
                sourceLang = sourceLang,
                targetLang = targetLang,
                translationAvailable = translationAvailable,
                translatorLoadState = translatorLoadState,
                inputText = inputText,
                outputText = outputText,
                isTranslating = isTranslating,
                isFavorite = favoriteRecord?.isFavorite == true,
                canSave = !isTranslating && favoriteRecord?.translatedText == outputText,
                micState = micState,
                speechError = speechError,
            ),
        actions =
            object : TextTranslateActions {
                override fun setSource(code: String) = viewModel.setSource(code)

                override fun setTarget(code: String) = viewModel.setTarget(code)

                override fun swap() {
                    if (sourceLang == Languages.AUTO.code) return
                    val outputIsCurrent =
                        outputText.isNotBlank() &&
                            outputInput == inputText &&
                            outputSource == sourceLang &&
                            outputTarget == targetLang
                    if (outputIsCurrent) {
                        val previousInput = inputText
                        val previousOutput = outputText
                        inputText = previousOutput
                        outputText = previousInput
                        outputInput = previousOutput
                        outputSource = targetLang
                        outputTarget = sourceLang
                    } else {
                        outputText = ""
                        outputInput = null
                        outputSource = null
                        outputTarget = null
                    }
                    viewModel.swap()
                }

                override fun setInput(text: String) {
                    speechError = null
                    inputText = text
                }

                override fun retryTranslatorLoad() = viewModel.retryTranslatorLoad()

                override fun toggleMic() {
                    when (micState) {
                        MicState.LISTENING -> speech.stop()
                        MicState.TRANSCRIBING -> Unit
                        MicState.IDLE -> micPermission()
                    }
                }

                override fun copyOutput() = copyToClipboard(context, outputText)

                override fun toggleFavorite() {
                    val record = favoriteRecord
                    if (record != null) {
                        viewModel.setFavorite(record.id, !record.isFavorite)
                    }
                }

                override fun speakOutput() {
                    viewModel.speak(outputText, targetLang) {
                        messenger.show(
                            message = missingVoiceMessage,
                            actionLabel = installLabel,
                            onAction = { installVoiceData(context, noVoiceInstallerMessage) },
                        )
                    }
                }

                override fun openCamera() = onOpenCamera()

                override fun openImage() = pickImage()

                override fun openHistory() = onOpenHistory()

                override fun openLanguagePicker(forSource: Boolean) = onOpenLanguagePicker(forSource)
            },
    )
}

/**
 * Open the TTS engine's voice-download screen. Not every engine declares the activity, so
 * a missing or restricted handler surfaces a message instead of crashing.
 */
private fun installVoiceData(
    context: Context,
    unavailableMessage: String,
) {
    val intent =
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Log.status(TEXT_TRANSLATE_TAG, "no activity for ACTION_INSTALL_TTS_DATA", e)
        AppMessages.show(unavailableMessage)
    } catch (e: SecurityException) {
        Log.status(TEXT_TRANSLATE_TAG, "denied launching ACTION_INSTALL_TTS_DATA", e)
        AppMessages.show(unavailableMessage)
    }
}

private fun copyToClipboard(
    context: Context,
    text: String,
) {
    if (text.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    try {
        clipboard?.setPrimaryClip(ClipData.newPlainText("translation", text))
    } catch (e: SecurityException) {
        Log.status(TEXT_TRANSLATE_TAG, "clipboard write denied", e)
    } catch (e: IllegalStateException) {
        Log.status(TEXT_TRANSLATE_TAG, "clipboard write failed", e)
    }
}
