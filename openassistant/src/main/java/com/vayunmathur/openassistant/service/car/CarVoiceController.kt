package com.vayunmathur.openassistant.service.car

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.CarVoiceEvent
import com.vayunmathur.openassistant.domain.CarVoiceState
import com.vayunmathur.openassistant.domain.formatForCarTts
import com.vayunmathur.openassistant.domain.reduceCarVoiceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hands-free voice controller for the Android Auto OpenAssistant screen.
 *
 * Orchestrates permission and model readiness checks, voice-only speech capture
 * and TTS playback via [CarVoiceAudio], and single-turn on-device inference via
 * [runCarVoiceInference]. Transcripts and answers stay strictly on the audio
 * path and never surface as car UI text.
 */
class CarVoiceController(
    context: Context,
) : DefaultLifecycleObserver {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val observers = CopyOnWriteArrayList<() -> Unit>()

    private var inferenceJob: Job? = null
    private var startCheckJob: Job? = null
    private var autoStarted = false
    private var destroyed = false

    private val audio =
        CarVoiceAudio(
            context = appContext,
            callbacks =
                object : CarVoiceAudio.Callbacks {
                    override fun onSpeechResult(transcript: String) = handleSpeechResult(transcript)

                    override fun onSpeechError(errorCode: Int) = handleSpeechError(errorCode)

                    override fun onSpeechUnavailable() = handleSpeechUnavailable()

                    override fun onTtsDone() {
                        dispatch(CarVoiceEvent.SpeechFinished)
                    }

                    override fun onTtsFailed() {
                        if (state is CarVoiceState.Speaking) {
                            dispatch(CarVoiceEvent.SpeechFailed(appContext.getString(R.string.car_voice_tts_failed)))
                        } else {
                            dispatch(CarVoiceEvent.SpeechFinished)
                        }
                    }

                    override fun onAudioFocusLost() = stop()
                },
        )

    /** Behavior-preserving test seams; production uses system checks and InferenceService. */
    internal var permissionCheck: () -> Boolean = {
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }
    internal var modelReadyCheck: () -> Boolean = { isCarModelDownloaded(appContext) }
    internal var inferenceRunner: suspend (String) -> CarInferenceOutcome = { transcript ->
        runCarVoiceInference(appContext, transcript)
    }

    /** Current driving-safe voice state rendered on the car template. */
    var state: CarVoiceState = CarVoiceState.Idle
        private set

    /** Registers [observer] to be notified on state transitions. */
    fun observe(observer: () -> Unit) {
        observers += observer
    }

    /** Unregisters [observer]. */
    fun unobserve(observer: () -> Unit) {
        observers -= observer
    }

    /**
     * Auto-starts listening once when the car screen opens, provided microphone
     * permission is granted and the model is downloaded.
     */
    fun autoStartIfReady() {
        if (autoStarted || destroyed) return
        autoStarted = true
        if (!permissionCheck()) {
            dispatch(CarVoiceEvent.PermissionMissing)
            return
        }
        startCheckJob?.cancel()
        startCheckJob =
            scope.launch {
                val ready = withContext(Dispatchers.IO) { modelReadyCheck() }
                if (destroyed) return@launch
                if (ready) {
                    beginListening()
                } else {
                    dispatch(CarVoiceEvent.ModelMissing)
                }
            }
    }

    /** Starts a fresh hands-free voice turn (cancelling any prior error cue). */
    fun startListening() {
        if (destroyed) return
        cancelJobsAndAudio(abandonFocus = false)
        if (!permissionCheck()) {
            dispatch(CarVoiceEvent.PermissionMissing)
            audio.speak(appContext.getString(R.string.car_voice_tts_permission_needed))
            return
        }
        startCheckJob?.cancel()
        startCheckJob =
            scope.launch {
                val ready = withContext(Dispatchers.IO) { modelReadyCheck() }
                if (destroyed) return@launch
                if (!ready) {
                    dispatch(CarVoiceEvent.ModelMissing)
                    audio.speak(appContext.getString(R.string.car_voice_tts_model_not_ready))
                } else {
                    beginListening()
                }
            }
    }

    /** Called after the user grants `RECORD_AUDIO` from the car prompt. */
    fun onPermissionGranted() {
        if (!destroyed) startListening()
    }

    /** Called when the user declines `RECORD_AUDIO`. */
    fun onPermissionDenied() {
        if (!destroyed) dispatch(CarVoiceEvent.PermissionMissing)
    }

    /** Cancels active listening, inference, or TTS playback and releases audio focus. */
    fun stop() {
        cancelJobsAndAudio(abandonFocus = true)
        dispatch(CarVoiceEvent.Stop)
    }

    override fun onStop(owner: LifecycleOwner) {
        if (state is CarVoiceState.Listening) {
            stop()
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        destroyed = true
        cancelJobsAndAudio(abandonFocus = true)
        scope.cancel()
        observers.clear()
        audio.destroy()
    }

    private fun beginListening() {
        if (destroyed) return
        dispatch(CarVoiceEvent.StartListening)
        audio.startListening()
    }

    private fun handleSpeechUnavailable() {
        val cue = appContext.getString(R.string.car_voice_tts_mic_unavailable)
        dispatch(CarVoiceEvent.RecognitionFailed(cue))
        audio.speak(cue)
    }

    private fun handleSpeechError(errorCode: Int) {
        if (errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            dispatch(CarVoiceEvent.PermissionMissing)
            audio.speak(appContext.getString(R.string.car_voice_tts_permission_needed))
            return
        }
        val cue =
            when (errorCode) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> appContext.getString(R.string.car_voice_tts_no_speech)
                else -> appContext.getString(R.string.car_voice_tts_mic_unavailable)
            }
        dispatch(CarVoiceEvent.RecognitionFailed(cue))
        audio.speak(cue)
    }

    internal fun handleSpeechResult(transcript: String) {
        if (transcript.isBlank()) {
            val cue = appContext.getString(R.string.car_voice_tts_no_speech)
            dispatch(CarVoiceEvent.RecognitionFailed(cue))
            audio.speak(cue)
            return
        }
        dispatch(CarVoiceEvent.SpeechCaptured(transcript))
        if (state !is CarVoiceState.Thinking) return
        inferenceJob?.cancel()
        inferenceJob =
            scope.launch {
                val outcome =
                    try {
                        inferenceRunner(transcript)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Throwable) {
                        Log.error(TAG, "Car inference failed", expected)
                        CarInferenceOutcome.Failure(appContext.getString(R.string.car_voice_tts_failed))
                    }
                if (destroyed || state !is CarVoiceState.Thinking) return@launch
                handleInferenceOutcome(outcome)
            }
    }

    private fun handleInferenceOutcome(outcome: CarInferenceOutcome) {
        when (outcome) {
            is CarInferenceOutcome.Reply -> {
                val spoken = formatForCarTts(outcome.text)
                dispatch(CarVoiceEvent.ReplyReady(outcome.text))
                when (val current = state) {
                    CarVoiceState.Speaking -> audio.speak(spoken)
                    is CarVoiceState.Error -> audio.speak(current.spokenPrompt)
                    else -> Unit
                }
            }
            is CarInferenceOutcome.Failure -> {
                dispatch(CarVoiceEvent.InferenceFailed(outcome.spokenPrompt))
                audio.speak(outcome.spokenPrompt)
            }
        }
    }

    private fun cancelJobsAndAudio(abandonFocus: Boolean) {
        startCheckJob?.cancel()
        startCheckJob = null
        inferenceJob?.cancel()
        inferenceJob = null
        audio.stopAll(abandonFocus = abandonFocus)
    }

    internal fun dispatch(event: CarVoiceEvent) {
        val next = reduceCarVoiceState(state, event)
        if (next == state) return
        state = next
        for (observer in observers) {
            observer()
        }
    }

    private companion object {
        const val TAG = "CarVoiceController"
    }
}
