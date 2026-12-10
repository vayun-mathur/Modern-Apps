package com.vayunmathur.translate.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import com.vayunmathur.library.log.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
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

/**
 * Binds [TranslateViewModel] to the stateless [TextTranslateScreen].
 *
 * Everything a `@Preview` cannot supply lives here: the speech recognizer, the microphone
 * permission launcher, the clipboard, and the debounced call into the translation engine.
 *
 * The NLLB-200 model is auto-installed on open via
 * [com.vayunmathur.library.downloadservice.InitialModelDownloadChecker] in MainActivity
 * (like OpenAssistant), so this screen never needs to show a manual Download button.
 * The ViewModel predates that gate, so its init attempt may already have
 * failed on a first run; entering this page re-attempts the load (below),
 * which is what turns a finished download into a ready translator without
 * an app restart.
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
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()

    val sourceLang by viewModel.sourceLang.collectAsState()
    val targetLang by viewModel.targetLang.collectAsState()
    val translationAvailable by viewModel.translationAvailable.collectAsState()
    val translatorLoadState by viewModel.translatorLoadState.collectAsState()
    val history by viewModel.history.collectAsState()

    // Re-attempt on entry: this page only composes after the model-download
    // gate has passed, while the ViewModel's init attempt ran before it.
    // Keyed on Unit so a Failed result does not auto-loop; the retry action
    // and scaffold pull-to-refresh are the explicit re-attempts after that.
    LaunchedEffect(Unit) { viewModel.loadTranslator() }

    var inputText by remember { mutableStateOf(initialText) }
    var outputText by remember { mutableStateOf("") }
    var isTranslating by remember { mutableStateOf(false) }

    // What the displayed output is a translation *of*: the input text and
    // language pair that produced it. The output is not cleared the moment
    // the input or pair changes (the previous result stays visible while the
    // new one is debounced/translated), so without this provenance the swap
    // action cannot tell a current result from a stale one — and swapping
    // with a stale (or still blank) output moves the wrong text into the
    // input field, discarding what the user has actually typed. Null when
    // there is no completed translation on show.
    var outputInput by remember { mutableStateOf<String?>(null) }
    var outputSource by remember { mutableStateOf<String?>(null) }
    var outputTarget by remember { mutableStateOf<String?>(null) }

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
    // The platform SpeechRecognizer, which routes to whichever RecognitionService the user
    // has selected. Installing the Speech app makes that fully offline (Whisper) without
    // this app needing its own model — see the <queries> entry in the manifest, which is
    // what lets us see an installed recognizer at all on Android 11+.
    val speech: SpeechRecognizerEngine = remember(context) { AndroidSpeechRecognizer(context) }
    var micState by remember { mutableStateOf(MicState.IDLE) }
    var speechError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(speech) { onDispose { speech.destroy() } }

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
            // Mic closed; the model is now transcribing. Only advance from LISTENING so a
            // late callback can't resurrect the button after we're already idle.
            onEndOfSpeech = { if (micState == MicState.LISTENING) micState = MicState.TRANSCRIBING },
        )
    }

    val micPermissionRequired = stringResource(R.string.mic_permission_required)
    val micPermission = rememberPermissionRequest(
        Manifest.permission.RECORD_AUDIO
    ) { granted ->
        if (granted) startListening() else speechError = micPermissionRequired
    }

    // Live, debounced translation as input / language selection changes.
    LaunchedEffect(inputText, sourceLang, targetLang, translationAvailable) {
        // Capture the request up front: these are the values the displayed
        // result and the history row must be attributed to.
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
        val translated = try {
            viewModel.translate(requestedInput).orEmpty()
        } finally {
            isTranslating = false
        }
        outputText = translated
        if (translated.isNotBlank()) {
            outputInput = requestedInput
            outputSource = requestedSource
            outputTarget = requestedTarget
            // Save every completed translation; the repository dedupes re-translations.
            // The effect's own captured pair, not a fresh read: the language can change
            // between the translate call and this write.
            viewModel.recordHistory(requestedInput, translated, requestedSource, requestedTarget)
        } else {
            outputInput = null
            outputSource = null
            outputTarget = null
        }
    }

    // Whether the current input + pair is already a favorite (for the star toggle).
    val favoriteRecord = history.firstOrNull {
        it.sourceText == inputText && it.sourceLang == sourceLang && it.targetLang == targetLang
    }

    // Read here, not in the callback below: stringResource is @Composable.
    val missingVoiceMessage = stringResource(
        R.string.no_voice_installed,
        Languages.byCode(targetLang).englishName,
    )
    val installLabel = stringResource(R.string.install_voice)

    // Gallery entry: the picker launcher lives here (the page owns activity results),
    // the gallery-image route opens once an image is chosen.
    val pickImage = rememberImagePickerLauncher(onPicked = onOpenImage)

    TextTranslateScreen(
        state = TextTranslateUiState(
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
        actions = object : TextTranslateActions {
            override fun setSource(code: String) = viewModel.setSource(code)
            override fun setTarget(code: String) = viewModel.setTarget(code)
            // Swap the languages, and the text along with them only when the
            // displayed output really is the completed translation of the
            // current input under the current pair — then the translation
            // becomes the thing being translated and the old input is its
            // (already correct) translation back. While a new input or pair
            // is still debounced/translating, the output is stale or blank:
            // moving it into the input would replace the user's text with
            // the previous translation (or with nothing), so in that case
            // only the languages swap, the current input stays, the stale
            // output is dropped, and the debounced effect re-translates.
            override fun swap() {
                if (sourceLang == Languages.AUTO.code) return
                val outputIsCurrent = outputText.isNotBlank() &&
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

            // Idle → start. Listening → end capture; the recognizer still delivers its last
            // result via onFinal, it does not cancel. Transcribing → busy finishing.
            override fun toggleMic() {
                when (micState) {
                    MicState.LISTENING -> speech.stop()
                    MicState.TRANSCRIBING -> Unit
                    MicState.IDLE -> micPermission()
                }
            }

            override fun copyOutput() = copyToClipboard(context, outputText)

            // Star the current translation: if it is already saved, flip its flag;
            // if the translation has not completed yet there is nothing to save.
            override fun toggleFavorite() {
                val record = favoriteRecord
                if (record != null) {
                    viewModel.setFavorite(record.id, !record.isFavorite)
                }
            }

            // Say so rather than let the engine read the translation out in the device's
            // language, and offer the engine's own voice-download screen as the fix.
            override fun speakOutput() {
                viewModel.speak(outputText, targetLang) {
                    messenger.show(
                        message = missingVoiceMessage,
                        actionLabel = installLabel,
                        onAction = { installVoiceData(context) },
                    )
                }
            }

            override fun openCamera() = onOpenCamera()

            override fun openImage() = pickImage()

            override fun openHistory() = onOpenHistory()

            override fun openLanguagePicker(forSource: Boolean) =
                onOpenLanguagePicker(forSource)
        },
    )
}

/**
 * Open the TTS engine's voice-download screen. Not every engine declares the activity, so
 * a missing handler is just a no-op rather than a crash.
 */
private fun installVoiceData(context: Context) {
    val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Log.status("TextTranslate", "no activity for ACTION_INSTALL_TTS_DATA", e)
    }
}

private fun copyToClipboard(context: Context, text: String) {
    if (text.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("translation", text))
}
