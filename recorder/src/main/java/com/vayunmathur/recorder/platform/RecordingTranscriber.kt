package com.vayunmathur.recorder.platform

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.appendTranscript
import com.vayunmathur.recorder.domain.joinTranscriptSegments
import java.io.File
import java.io.IOException

/** Selected platform [SpeechRecognizer] creation path. */
internal enum class RecognizerSelection {
    /** User-configured system recognition service verified to be offline (e.g. MA Speech). */
    SYSTEM_OFFLINE,

    /** ROM-provided on-device recognizer (`createOnDeviceSpeechRecognizer`). */
    ON_DEVICE,

    /** User-configured system recognition service (`createSpeechRecognizer`) with offline preference. */
    SYSTEM_DEFAULT,

    /** Neither an on-device recognizer nor any system recognition service is available. */
    UNAVAILABLE,
}

/**
 * Chooses how [RecordingTranscriber] creates a [SpeechRecognizer]:
 * 1. If the user's selected system recognition service is verified offline (e.g. MA Speech
 *    or another non-networked service), prefer [RecognizerSelection.SYSTEM_OFFLINE] so the
 *    user's configured offline engine is honored even on ROMs that also bundle their own.
 * 2. Otherwise prefer [RecognizerSelection.ON_DEVICE] when the ROM provides one.
 * 3. Otherwise use [RecognizerSelection.SYSTEM_DEFAULT] (with `EXTRA_PREFER_OFFLINE`), which
 *    is required on GrapheneOS / AOSP / MAOS where `isOnDeviceRecognitionAvailable` is false
 *    because no ROM-hardcoded on-device service exists and MA Speech registers as a regular
 *    system `RecognitionService`.
 */
internal fun selectRecognizerMode(
    onDeviceAvailable: Boolean,
    systemAvailable: Boolean,
    selectedSystemIsOffline: Boolean,
): RecognizerSelection =
    when {
        systemAvailable && selectedSystemIsOffline -> RecognizerSelection.SYSTEM_OFFLINE
        onDeviceAvailable -> RecognizerSelection.ON_DEVICE
        systemAvailable -> RecognizerSelection.SYSTEM_DEFAULT
        else -> RecognizerSelection.UNAVAILABLE
    }

/**
 * Returns true when the user's configured `voice_recognition_service` is MA Speech or any
 * installed recognition-service package that does not request `android.permission.INTERNET`.
 */
internal fun isSelectedSystemRecognizerOffline(context: Context): Boolean {
    val raw =
        try {
            Settings.Secure.getString(context.contentResolver, VOICE_RECOGNITION_SERVICE_KEY)
        } catch (expected: SecurityException) {
            Log.debug(TRANSCRIBER_TAG, "Unable to read voice_recognition_service", expected)
            null
        } catch (expected: RuntimeException) {
            Log.debug(TRANSCRIBER_TAG, "Unable to read voice_recognition_service", expected)
            null
        }
    val component = raw?.let(ComponentName::unflattenFromString) ?: return false
    if (component.packageName == MA_SPEECH_PACKAGE) return true
    val info =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    component.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(component.packageName, PackageManager.GET_PERMISSIONS)
            }
        } catch (expected: PackageManager.NameNotFoundException) {
            Log.debug(TRANSCRIBER_TAG, "Selected recognition service package not visible", expected)
            null
        } catch (expected: RuntimeException) {
            Log.debug(TRANSCRIBER_TAG, "Failed inspecting selected recognition service permissions", expected)
            null
        } ?: return false
    return Manifest.permission.INTERNET !in info.requestedPermissions.orEmpty()
}

private const val TRANSCRIBER_TAG = "RecordingTranscriber"
private const val VOICE_RECOGNITION_SERVICE_KEY = "voice_recognition_service"
private const val MA_SPEECH_PACKAGE = "com.vayunmathur.speech"

/**
 * Transcribes a saved recording with the platform [SpeechRecognizer], preferring
 * a configured offline system recognition service (such as MA Speech's offline
 * Whisper service) or the ROM's on-device recognizer, and falling back to the
 * configured system recognition service with `EXTRA_PREFER_OFFLINE`. When no
 * recognizer exists on the device, the caller is told via [Callbacks.onUnavailable].
 *
 * The platform recognizer listens live (it has no file input), so the
 * recording is played back through the speaker while the recognizer
 * listens. Listening starts as soon as audio is prepared and playback
 * begins on [RecognitionListener.onReadyForSpeech] (with a short fallback
 * timer) so the opening words are not lost while the service binds.
 * Recognition is utterance-based, so each final result becomes one segment
 * and listening restarts while playback continues; partial results stream
 * to [Callbacks.onPreview] and a partial left behind by an error is kept as
 * a segment rather than dropped. Playback finishing flushes the last
 * utterance and completes the session.
 *
 * Must be created and used on the main thread (a [SpeechRecognizer]
 * requirement); audio preparation runs asynchronously via [MediaPlayer.prepareAsync]
 * and the recognizer service does its own work off-thread.
 */
class RecordingTranscriber(
    private val context: Context,
    private val callbacks: Callbacks,
) {
    /** Session events: previews stream, then exactly one terminal event. */
    interface Callbacks {
        /** Latest assembled text (final segments plus the live partial). */
        fun onPreview(text: String)

        /** Terminal: the full assembled transcript (possibly empty). */
        fun onFinished(text: String)

        /** Terminal: no speech recognizer exists on this device. */
        fun onUnavailable()

        /** Terminal: transcription failed; [message] is user-readable. */
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val startPlaybackFallback = Runnable { startPlaybackIfNeeded() }
    private var recognizer: SpeechRecognizer? = null
    private var player: MediaPlayer? = null
    private var segments: List<String> = emptyList()
    private var lastPartial: String = ""
    private var consecutiveErrors = 0
    private var playerPrepared = false
    private var playbackStarted = false
    private var playbackDone = false
    private var finished = false

    /** True when either an on-device recognizer or a system recognition service exists. */
    fun isAvailable(): Boolean = resolveRecognizerMode() != RecognizerSelection.UNAVAILABLE

    /**
     * Starts transcribing [file] from the beginning. Reports
     * [Callbacks.onUnavailable] instead of starting when no recognizer exists.
     */
    fun start(file: File) {
        destroy()
        finished = false
        playerPrepared = false
        playbackStarted = false
        playbackDone = false
        consecutiveErrors = 0
        segments = emptyList()
        lastPartial = ""
        val mode = resolveRecognizerMode()
        if (mode == RecognizerSelection.UNAVAILABLE) {
            finished = true
            callbacks.onUnavailable()
            return
        }
        val created = createRecognizer(mode) ?: return
        recognizer = created
        created.setRecognitionListener(listener)
        prepareAudioAsync(file)
    }

    /** Stops the session without a terminal callback (the owner is leaving). */
    fun destroy() {
        finished = true
        playerPrepared = false
        playbackStarted = false
        mainHandler.removeCallbacksAndMessages(null)
        releaseResources()
    }

    private fun resolveRecognizerMode(): RecognizerSelection {
        val systemAvailable = isSystemRecognitionAvailable()
        val onDeviceAvailable = isOnDeviceAvailable()
        val selectedOffline = systemAvailable && isSelectedSystemRecognizerOffline(context)
        return selectRecognizerMode(
            onDeviceAvailable = onDeviceAvailable,
            systemAvailable = systemAvailable,
            selectedSystemIsOffline = selectedOffline,
        )
    }

    private fun isOnDeviceAvailable(): Boolean =
        try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "Failed checking on-device speech recognition availability", expected)
            false
        }

    private fun isSystemRecognitionAvailable(): Boolean =
        try {
            SpeechRecognizer.isRecognitionAvailable(context)
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "Failed checking system speech recognition availability", expected)
            false
        }

    private fun createRecognizer(mode: RecognizerSelection): SpeechRecognizer? =
        try {
            when (mode) {
                RecognizerSelection.ON_DEVICE -> createOnDeviceWithSystemFallback()
                RecognizerSelection.SYSTEM_OFFLINE,
                RecognizerSelection.SYSTEM_DEFAULT,
                -> SpeechRecognizer.createSpeechRecognizer(context)
                RecognizerSelection.UNAVAILABLE -> null
            }
        } catch (expected: SecurityException) {
            Log.error(TRANSCRIBER_TAG, "Security denial creating SpeechRecognizer", expected)
            failWith(context.getString(R.string.microphone_permission_needed))
            null
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "Failed creating SpeechRecognizer", expected)
            failWith(context.getString(R.string.speech_recognition_error))
            null
        }

    private fun createOnDeviceWithSystemFallback(): SpeechRecognizer =
        try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (expected: SecurityException) {
            throw expected
        } catch (expected: RuntimeException) {
            if (!isSystemRecognitionAvailable()) throw expected
            Log.status(TRANSCRIBER_TAG, "On-device SpeechRecognizer creation failed; falling back to system", expected)
            SpeechRecognizer.createSpeechRecognizer(context)
        }

    private fun prepareAudioAsync(file: File) {
        val mediaPlayer = MediaPlayer()
        try {
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.setOnPreparedListener { readyPlayer ->
                if (finished) {
                    releasePlayerQuietly(readyPlayer)
                    return@setOnPreparedListener
                }
                playerPrepared = true
                startListening()
                if (!finished) {
                    mainHandler.postDelayed(startPlaybackFallback, READY_FALLBACK_MS)
                }
            }
            mediaPlayer.setOnCompletionListener {
                if (finished) return@setOnCompletionListener
                playbackDone = true
                try {
                    recognizer?.stopListening()
                } catch (expected: RuntimeException) {
                    Log.debug(TRANSCRIBER_TAG, "SpeechRecognizer.stopListening failed on completion", expected)
                }
                // Flush fallback: finish with what we have if no terminal event follows.
                mainHandler.postDelayed({ finish() }, FLUSH_TIMEOUT_MS)
            }
            mediaPlayer.setOnErrorListener { _, what, extra ->
                Log.error(TRANSCRIBER_TAG, "Transcriber MediaPlayer error what=$what extra=$extra")
                failWith(context.getString(R.string.playback_failed))
                true
            }
            player = mediaPlayer
            mediaPlayer.prepareAsync()
        } catch (expected: IOException) {
            Log.error(TRANSCRIBER_TAG, "I/O error preparing audio for transcription", expected)
            releasePlayerQuietly(mediaPlayer)
            failWith(context.getString(R.string.playback_failed))
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "Runtime error preparing audio for transcription", expected)
            releasePlayerQuietly(mediaPlayer)
            failWith(context.getString(R.string.playback_failed))
        }
    }

    private fun startPlaybackIfNeeded() {
        if (finished || !playerPrepared) return
        if (playbackStarted || playbackDone) return
        val activePlayer = player ?: return
        playbackStarted = true
        mainHandler.removeCallbacks(startPlaybackFallback)
        try {
            activePlayer.start()
        } catch (expected: IllegalStateException) {
            Log.error(TRANSCRIBER_TAG, "MediaPlayer.start failed during transcription", expected)
            failWith(context.getString(R.string.playback_failed))
        }
    }

    private fun startListening() {
        if (finished) return
        val intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        try {
            recognizer?.startListening(intent)
        } catch (expected: SecurityException) {
            Log.error(TRANSCRIBER_TAG, "SpeechRecognizer.startListening denied", expected)
            failWith(context.getString(R.string.microphone_permission_needed))
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "SpeechRecognizer.startListening failed", expected)
            failWith(context.getString(R.string.speech_recognition_error))
        }
    }

    private fun restartListeningSoon() {
        if (finished || playbackDone) return
        mainHandler.postDelayed({ startListening() }, RESTART_DELAY_MS)
    }

    private fun finish() {
        if (finished) return
        finished = true
        mainHandler.removeCallbacksAndMessages(null)
        val text = joinTranscriptSegments(segments + listOf(lastPartial))
        releaseResources()
        callbacks.onFinished(text)
    }

    private fun releaseResources() {
        player?.let(::releasePlayerQuietly)
        player = null
        recognizer?.let { active ->
            try {
                active.cancel()
            } catch (expected: RuntimeException) {
                Log.debug(TRANSCRIBER_TAG, "SpeechRecognizer.cancel failed during cleanup", expected)
            }
            try {
                active.destroy()
            } catch (expected: RuntimeException) {
                Log.debug(TRANSCRIBER_TAG, "SpeechRecognizer.destroy failed during cleanup", expected)
            }
        }
        recognizer = null
    }

    private fun releasePlayerQuietly(active: MediaPlayer) {
        try {
            if (active.isPlaying) active.stop()
        } catch (expected: IllegalStateException) {
            Log.debug(TRANSCRIBER_TAG, "Transcriber MediaPlayer.stop failed during cleanup", expected)
        }
        try {
            active.release()
        } catch (expected: RuntimeException) {
            Log.debug(TRANSCRIBER_TAG, "Transcriber MediaPlayer.release failed during cleanup", expected)
        }
    }

    private fun previewText(): String = appendTranscript(joinTranscriptSegments(segments), lastPartial)

    private fun handleRecognizerError(error: Int) {
        when {
            playbackDone -> finish()
            error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer insufficient permissions")
                failWith(context.getString(R.string.microphone_permission_needed))
            }
            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer busy")
                failWith(context.getString(R.string.recognizer_busy))
            }
            error in TERMINAL_ERRORS -> {
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer terminal error code=$error")
                failWith(context.getString(R.string.speech_recognition_error))
            }
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                restartListeningSoon()
            else -> {
                consecutiveErrors += 1
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer transient error code=$error count=$consecutiveErrors")
                if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                    failWith(context.getString(R.string.speech_recognition_error))
                } else {
                    restartListeningSoon()
                }
            }
        }
    }

    private val listener =
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (finished) return
                startPlaybackIfNeeded()
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (finished) return
                firstResult(partialResults)?.let { partial ->
                    consecutiveErrors = 0
                    lastPartial = partial
                    callbacks.onPreview(previewText())
                }
            }

            override fun onResults(results: Bundle?) {
                if (finished) return
                consecutiveErrors = 0
                firstResult(results)?.let { finalText ->
                    segments = segments + finalText
                }
                lastPartial = ""
                callbacks.onPreview(joinTranscriptSegments(segments))
                if (playbackDone) finish() else restartListeningSoon()
            }

            override fun onError(error: Int) {
                if (finished) return
                // Keep a partial the recognizer left behind instead of dropping it.
                if (lastPartial.isNotBlank()) {
                    segments = segments + lastPartial
                    lastPartial = ""
                    callbacks.onPreview(joinTranscriptSegments(segments))
                }
                handleRecognizerError(error)
            }
        }

    private fun failWith(message: String) {
        if (finished) return
        destroy()
        callbacks.onError(message)
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }

    /** Timing and error-classification constants for session restarts and flush. */
    private companion object {
        const val READY_FALLBACK_MS = 1_500L
        const val RESTART_DELAY_MS = 300L
        const val FLUSH_TIMEOUT_MS = 15_000L
        const val MAX_CONSECUTIVE_ERRORS = 5
        val TERMINAL_ERRORS =
            setOf(
                SpeechRecognizer.ERROR_AUDIO,
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
                SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
            )
    }
}
