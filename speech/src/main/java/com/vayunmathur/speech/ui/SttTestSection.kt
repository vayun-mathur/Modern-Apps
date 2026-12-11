package com.vayunmathur.speech.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.speech.R

private const val STT_UI_TAG = "SttTestSection"

@Composable
internal fun SttTestSection(
    enabled: Boolean,
    status: String,
    isError: Boolean,
    result: String,
    onStatus: (String, Boolean) -> Unit,
    onResult: (String) -> Unit,
) {
    val context = LocalContext.current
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
                modifier = Modifier.semantics { heading() },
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
                        onStatus = onStatus,
                        onResult = onResult,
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
                    modifier =
                        Modifier.semantics {
                            liveRegion = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
                        },
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (result.isNotBlank()) {
                Text(
                    stringResource(R.string.heard, result),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

@Suppress("TooGenericExceptionCaught")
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
    val sr =
        try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            Log.error(STT_UI_TAG, "createSpeechRecognizer failed", e)
            onStatus(context.getString(R.string.status_recognizer_failed), true)
            return
        }
    recognizer.value = sr
    sr.setRecognitionListener(
        object : RecognitionListener {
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
                    val heard =
                        results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                            .trim()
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

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit
        },
    )
    val intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        }
    try {
        sr.startListening(intent)
    } catch (e: Exception) {
        Log.error(STT_UI_TAG, "startListening failed", e)
        if (recognizer.value === sr) recognizer.value = null
        sr.destroy()
        onStatus(context.getString(R.string.status_recognizer_failed), true)
    }
}

private fun recognitionErrorText(
    context: Context,
    error: Int,
): String =
    when (error) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        -> context.getString(R.string.status_no_speech)
        SpeechRecognizer.ERROR_AUDIO -> context.getString(R.string.status_audio_error)
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> context.getString(R.string.status_recognizer_busy)
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            context.getString(R.string.status_mic_permission_needed)
        else -> context.getString(R.string.status_error, error)
    }
