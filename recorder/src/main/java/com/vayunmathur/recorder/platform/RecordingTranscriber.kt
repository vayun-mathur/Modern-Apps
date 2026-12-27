package com.vayunmathur.recorder.platform

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.Pcm16kMonoResampler
import com.vayunmathur.recorder.domain.appendTranscript
import com.vayunmathur.recorder.domain.joinTranscriptSegments
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** One installed `android.speech.RecognitionService` discovered via [PackageManager]. */
internal data class InstalledRecognitionService(
    val component: ComponentName,
    val isOffline: Boolean,
)

/** Selected platform [SpeechRecognizer] creation target. */
internal sealed interface RecognizerTarget {
    /** Bind a specific installed `RecognitionService` component (e.g. MA Speech). */
    data class ExplicitService(
        val component: ComponentName,
        val isMaSpeech: Boolean,
        val isOffline: Boolean,
    ) : RecognizerTarget

    /** ROM-provided on-device recognizer (`createOnDeviceSpeechRecognizer`). */
    data object OnDevice : RecognizerTarget

    /** User-configured system recognition service (`createSpeechRecognizer(context)`). */
    data object SystemDefault : RecognizerTarget

    /** Neither an on-device recognizer nor any installed recognition service is available. */
    data object Unavailable : RecognizerTarget
}

/**
 * Chooses how [RecordingTranscriber] binds a [SpeechRecognizer]:
 * 1. If the user's selected `voice_recognition_service` is installed and offline, bind it explicitly.
 * 2. Else if MA Speech (`com.vayunmathur.speech`) is installed, bind its `RecognitionService`
 *    explicitly — works out of the box on GrapheneOS / AOSP / MAOS even when `voice_recognition_service`
 *    has never been configured in system settings.
 * 3. Else prefer the ROM's built-in on-device recognizer when available.
 * 4. Else bind any other installed offline `RecognitionService` (package without `INTERNET`).
 * 5. Else use the user's configured system default (if installed), or the first installed service,
 *    with `EXTRA_PREFER_OFFLINE = true`.
 */
internal fun selectRecognizerTarget(
    onDeviceAvailable: Boolean,
    installedServices: List<InstalledRecognitionService>,
    selectedSystemComponent: ComponentName?,
): RecognizerTarget {
    val selectedService =
        selectedSystemComponent?.let { selected ->
            installedServices.firstOrNull { it.component == selected }
        }
    val maSpeech = installedServices.firstOrNull { it.component.packageName == MA_SPEECH_PACKAGE }
    val otherOffline = installedServices.firstOrNull { it.isOffline }
    val firstInstalled = installedServices.firstOrNull()
    return when {
        selectedService != null && selectedService.isOffline ->
            RecognizerTarget.ExplicitService(
                component = selectedService.component,
                isMaSpeech = selectedService.component.packageName == MA_SPEECH_PACKAGE,
                isOffline = true,
            )
        maSpeech != null ->
            RecognizerTarget.ExplicitService(
                component = maSpeech.component,
                isMaSpeech = true,
                isOffline = true,
            )
        onDeviceAvailable -> RecognizerTarget.OnDevice
        otherOffline != null ->
            RecognizerTarget.ExplicitService(
                component = otherOffline.component,
                isMaSpeech = false,
                isOffline = true,
            )
        selectedService != null -> RecognizerTarget.SystemDefault
        firstInstalled != null ->
            RecognizerTarget.ExplicitService(
                component = firstInstalled.component,
                isMaSpeech = false,
                isOffline = false,
            )
        else -> RecognizerTarget.Unavailable
    }
}

/** Reads `Settings.Secure.VOICE_RECOGNITION_SERVICE` safely, returning null if unset or unreadable. */
internal fun readSelectedSystemRecognizer(context: Context): ComponentName? {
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
    return raw?.let(ComponentName::unflattenFromString)
}

/** Returns true when [packageName] is MA Speech or does not request `android.permission.INTERNET`. */
internal fun isRecognitionPackageOffline(
    context: Context,
    packageName: String,
): Boolean {
    if (packageName == MA_SPEECH_PACKAGE) return true
    val info =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            }
        } catch (expected: PackageManager.NameNotFoundException) {
            Log.debug(TRANSCRIBER_TAG, "Recognition service package not visible: $packageName", expected)
            null
        } catch (expected: RuntimeException) {
            Log.debug(TRANSCRIBER_TAG, "Failed inspecting recognition service permissions", expected)
            null
        } ?: return false
    return Manifest.permission.INTERNET !in info.requestedPermissions.orEmpty()
}

/** Queries all visible `android.speech.RecognitionService` implementations on the device. */
internal fun queryInstalledRecognitionServices(context: Context): List<InstalledRecognitionService> {
    val intent = Intent(RecognitionService.SERVICE_INTERFACE)
    val resolved =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentServices(
                    intent,
                    PackageManager.ResolveInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentServices(intent, 0)
            }
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "Failed querying installed recognition services", expected)
            emptyList()
        }
    return resolved
        .mapNotNull { info ->
            val serviceInfo = info.serviceInfo ?: return@mapNotNull null
            val component = ComponentName(serviceInfo.packageName, serviceInfo.name)
            InstalledRecognitionService(
                component = component,
                isOffline = isRecognitionPackageOffline(context, serviceInfo.packageName),
            )
        }.distinctBy { it.component }
}

private const val TRANSCRIBER_TAG = "RecordingTranscriber"
private const val VOICE_RECOGNITION_SERVICE_KEY = "voice_recognition_service"
private const val MA_SPEECH_PACKAGE = "com.vayunmathur.speech"

/** Matches `RecognizerIntent.EXTRA_AUDIO_SOURCE` (API 33+ constant, safe on API 31+). */
internal const val EXTRA_AUDIO_SOURCE = "android.speech.extra.AUDIO_SOURCE"
internal const val EXTRA_AUDIO_SOURCE_CHANNEL_COUNT = "android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT"
internal const val EXTRA_AUDIO_SOURCE_ENCODING = "android.speech.extra.AUDIO_SOURCE_ENCODING"
internal const val EXTRA_AUDIO_SOURCE_SAMPLING_RATE = "android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE"
internal const val EXTRA_SEGMENTED_SESSION = "android.speech.extra.SEGMENTED_SESSION"

/**
 * Transcribes a saved recording silently on-device by decoding the recording file (M4A/AAC, WAV,
 * etc.) off the main thread to 16 kHz mono 16-bit little-endian PCM and passing a read-only
 * [ParcelFileDescriptor] via `RecognizerIntent.EXTRA_AUDIO_SOURCE` to the selected
 * [SpeechRecognizer] (preferring MA Speech or another offline `RecognitionService`, then the ROM's
 * on-device recognizer, then the system recognition service with `EXTRA_PREFER_OFFLINE`).
 *
 * Because the full decoded PCM lives in a temporary file descriptor, transcription never plays
 * audio aloud through the speaker, never depends on microphone volume or echo cancellation, and
 * cannot deadlock a fixed-size pipe buffer. All [SpeechRecognizer] calls execute on the main
 * thread as required by Android.
 */
class RecordingTranscriber internal constructor(
    private val context: Context,
    private val callbacks: Callbacks,
    private val decodeFile: (File, () -> Boolean) -> DecodedPcmFile?,
    private val runAsync: (() -> Unit) -> Unit,
) {
    constructor(
        context: Context,
        callbacks: Callbacks,
    ) : this(
        context = context,
        callbacks = callbacks,
        decodeFile = { file, isCancelled -> decodeRecordingToPcm16k(file, context.cacheDir, isCancelled) },
        runAsync = { task ->
            Thread(task, "recorder-pcm-decode").apply {
                isDaemon = true
                start()
            }
        },
    )

    /** Session events: previews stream, then exactly one terminal event. */
    interface Callbacks {
        /** Latest assembled text (completed segments plus the live partial). */
        fun onPreview(text: String)

        /** Terminal: the full assembled transcript (possibly empty). */
        fun onFinished(text: String)

        /** Terminal: no speech recognizer exists on this device. */
        fun onUnavailable()

        /** Terminal: transcription failed; [message] is user-readable. */
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionCounter = AtomicLong(0L)
    private val inactivityWatchdog =
        Runnable {
            Log.status(TRANSCRIBER_TAG, "SpeechRecognizer timed out waiting for transcription result")
            failWith(context.getString(R.string.speech_recognition_error))
        }

    private var activeTarget: RecognizerTarget = RecognizerTarget.Unavailable
    private var recognizer: SpeechRecognizer? = null
    private var decodedPcmFile: File? = null
    private var audioSourcePfd: ParcelFileDescriptor? = null
    private var segments: List<String> = emptyList()
    private var lastPartial: String = ""
    private var segmentedActive = false
    private var retriedWithoutSegmented = false
    private var receivedAnyCallback = false
    private var finished = true

    /** True when either an on-device recognizer or an installed recognition service exists. */
    fun isAvailable(): Boolean = resolveRecognizerTarget() != RecognizerTarget.Unavailable

    /**
     * Starts silent file transcription for [file] from the beginning. Reports
     * [Callbacks.onUnavailable] instead of starting when no recognizer exists.
     */
    fun start(file: File) {
        runOnMain { startOnMain(file) }
    }

    /** Stops the session without a terminal callback (the owner is leaving). */
    fun destroy() {
        sessionCounter.incrementAndGet()
        finished = true
        runOnMain {
            mainHandler.removeCallbacksAndMessages(null)
            releaseResourcesOnMain()
        }
    }

    private fun startOnMain(file: File) {
        val sessionId = sessionCounter.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
        releaseResourcesOnMain()
        finished = false
        segments = emptyList()
        lastPartial = ""
        segmentedActive = false
        retriedWithoutSegmented = false
        receivedAnyCallback = false

        val target = resolveRecognizerTarget()
        activeTarget = target
        if (target == RecognizerTarget.Unavailable) {
            finished = true
            callbacks.onUnavailable()
            return
        }
        if (!file.isFile || file.length() <= 0L) {
            failWith(context.getString(R.string.playback_failed))
            return
        }

        runAsync {
            val isCancelled = { sessionCounter.get() != sessionId }
            val decoded = decodeFile(file, isCancelled)
            if (isCancelled()) {
                decoded?.file?.let(::deleteTempFileQuietly)
                return@runAsync
            }
            mainHandler.post {
                if (finished || sessionCounter.get() != sessionId) {
                    decoded?.file?.let(::deleteTempFileQuietly)
                    return@post
                }
                if (decoded == null) {
                    failWith(context.getString(R.string.playback_failed))
                    return@post
                }
                if (decoded.sampleCount <= 0L) {
                    deleteTempFileQuietly(decoded.file)
                    finish()
                    return@post
                }
                decodedPcmFile = decoded.file
                val useSegmented = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                startRecognitionOnMain(target, decoded.file, useSegmented)
            }
        }
    }

    private fun startRecognitionOnMain(
        target: RecognizerTarget,
        pcmFile: File,
        useSegmented: Boolean,
    ) {
        releaseRecognizerAndPfdOnMain()
        val created = createRecognizer(target) ?: return
        val pfd =
            try {
                ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (expected: IOException) {
                Log.error(TRANSCRIBER_TAG, "Failed opening decoded PCM file for transcription", expected)
                destroyRecognizerQuietly(created)
                failWith(context.getString(R.string.playback_failed))
                return
            }
        recognizer = created
        audioSourcePfd = pfd
        segmentedActive = useSegmented
        receivedAnyCallback = false
        created.setRecognitionListener(listener)

        val intent = buildRecognitionIntent(pfd, useSegmented)
        resetWatchdog()
        try {
            created.startListening(intent)
        } catch (expected: SecurityException) {
            Log.error(TRANSCRIBER_TAG, "SpeechRecognizer.startListening denied", expected)
            failWith(context.getString(R.string.microphone_permission_needed))
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "SpeechRecognizer.startListening failed", expected)
            failWith(context.getString(R.string.speech_recognition_error))
        }
    }

    private fun buildRecognitionIntent(
        pfd: ParcelFileDescriptor,
        useSegmented: Boolean,
    ): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(EXTRA_AUDIO_SOURCE, pfd)
            putExtra(EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Pcm16kMonoResampler.TARGET_SAMPLE_RATE)
            if (useSegmented) {
                putExtra(EXTRA_SEGMENTED_SESSION, EXTRA_AUDIO_SOURCE)
            }
        }

    private fun resolveRecognizerTarget(): RecognizerTarget {
        val installed = queryInstalledRecognitionServices(context)
        val onDevice = isOnDeviceAvailable()
        val selected = readSelectedSystemRecognizer(context)
        return selectRecognizerTarget(
            onDeviceAvailable = onDevice,
            installedServices = installed,
            selectedSystemComponent = selected,
        )
    }

    private fun isOnDeviceAvailable(): Boolean =
        try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } catch (expected: RuntimeException) {
            Log.error(TRANSCRIBER_TAG, "Failed checking on-device speech recognition availability", expected)
            false
        }

    private fun createRecognizer(target: RecognizerTarget): SpeechRecognizer? =
        try {
            when (target) {
                is RecognizerTarget.ExplicitService ->
                    SpeechRecognizer.createSpeechRecognizer(context, target.component)
                RecognizerTarget.OnDevice -> createOnDeviceWithSystemFallback()
                RecognizerTarget.SystemDefault -> SpeechRecognizer.createSpeechRecognizer(context)
                RecognizerTarget.Unavailable -> null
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
            val installed = queryInstalledRecognitionServices(context)
            val fallback = installed.firstOrNull() ?: throw expected
            Log.status(
                TRANSCRIBER_TAG,
                "On-device SpeechRecognizer failed; falling back to ${fallback.component}",
                expected,
            )
            SpeechRecognizer.createSpeechRecognizer(context, fallback.component)
        }

    private fun resetWatchdog() {
        mainHandler.removeCallbacks(inactivityWatchdog)
        if (!finished) {
            mainHandler.postDelayed(inactivityWatchdog, INACTIVITY_TIMEOUT_MS)
        }
    }

    private fun finish() {
        if (finished) return
        finished = true
        sessionCounter.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
        val text = joinTranscriptSegments(segments + listOf(lastPartial))
        releaseResourcesOnMain()
        callbacks.onFinished(text)
    }

    private fun failWith(message: String) {
        if (finished) return
        finished = true
        sessionCounter.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
        releaseResourcesOnMain()
        callbacks.onError(message)
    }

    private fun releaseResourcesOnMain() {
        releaseRecognizerAndPfdOnMain()
        decodedPcmFile?.let(::deleteTempFileQuietly)
        decodedPcmFile = null
    }

    private fun releaseRecognizerAndPfdOnMain() {
        recognizer?.let(::destroyRecognizerQuietly)
        recognizer = null
        audioSourcePfd?.let { pfd ->
            try {
                pfd.close()
            } catch (expected: IOException) {
                Log.debug(TRANSCRIBER_TAG, "Audio source ParcelFileDescriptor.close failed", expected)
            }
        }
        audioSourcePfd = null
    }

    private fun destroyRecognizerQuietly(active: SpeechRecognizer) {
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

    private fun deleteTempFileQuietly(file: File) {
        if (file.exists() && !file.delete()) {
            Log.debug(TRANSCRIBER_TAG, "Failed deleting temp PCM file ${file.name}")
        }
    }

    private fun previewText(): String = appendTranscript(joinTranscriptSegments(segments), lastPartial)

    private fun handleRecognizerError(error: Int) {
        val pcmFile = decodedPcmFile
        val canRetryWithoutSegmented =
            segmentedActive &&
                !receivedAnyCallback &&
                !retriedWithoutSegmented &&
                pcmFile != null &&
                (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_SERVER)
        if (canRetryWithoutSegmented) {
            Log.status(TRANSCRIBER_TAG, "Segmented session error=$error; retrying without EXTRA_SEGMENTED_SESSION")
            retriedWithoutSegmented = true
            startRecognitionOnMain(activeTarget, pcmFile, useSegmented = false)
            return
        }
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            -> finish()
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer insufficient permissions")
                failWith(context.getString(R.string.microphone_permission_needed))
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer busy")
                failWith(context.getString(R.string.recognizer_busy))
            }
            else -> {
                Log.status(TRANSCRIBER_TAG, "SpeechRecognizer error code=$error")
                failWith(context.getString(R.string.speech_recognition_error))
            }
        }
    }

    private val listener =
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (finished) return
                receivedAnyCallback = true
                resetWatchdog()
            }

            override fun onBeginningOfSpeech() {
                if (finished) return
                receivedAnyCallback = true
                resetWatchdog()
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (finished) return
                resetWatchdog()
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (finished) return
                resetWatchdog()
            }

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (finished) return
                receivedAnyCallback = true
                resetWatchdog()
                firstResult(partialResults)?.let { partial ->
                    lastPartial = partial
                    callbacks.onPreview(previewText())
                }
            }

            override fun onSegmentResults(segmentResults: Bundle) {
                if (finished) return
                receivedAnyCallback = true
                resetWatchdog()
                firstResult(segmentResults)?.let { segment ->
                    segments = segments + segment
                }
                lastPartial = ""
                callbacks.onPreview(joinTranscriptSegments(segments))
            }

            override fun onEndOfSegmentedSession() {
                if (finished) return
                finish()
            }

            override fun onResults(results: Bundle?) {
                if (finished) return
                firstResult(results)?.let { finalText ->
                    segments = segments + finalText
                }
                lastPartial = ""
                finish()
            }

            override fun onError(error: Int) {
                if (finished) return
                if (lastPartial.isNotBlank()) {
                    segments = segments + lastPartial
                    lastPartial = ""
                    callbacks.onPreview(joinTranscriptSegments(segments))
                }
                handleRecognizerError(error)
            }
        }

    private fun firstResult(bundle: Bundle?): String? =
        bundle
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    /** Watchdog timeout bounding a stalled recognizer session. */
    private companion object {
        const val INACTIVITY_TIMEOUT_MS = 120_000L
    }
}
