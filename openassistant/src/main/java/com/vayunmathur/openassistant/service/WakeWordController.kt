package com.vayunmathur.openassistant.service

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.service.voice.AlwaysOnHotwordDetector
import android.service.voice.VoiceInteractionService
import com.vayunmathur.library.log.Log
import com.vayunmathur.openassistant.MainActivity
import com.vayunmathur.openassistant.data.OpenAssistantPrefs
import com.vayunmathur.openassistant.domain.WakeWordState
import java.util.Locale
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Owns the DSP (SoundTrigger) always-on hotword detector for the wake word.
 *
 * The proper Android path: only the platform-bound
 * [OpenAssistantVoiceInteractionService] can create an
 * [AlwaysOnHotwordDetector]; this controller holds that service (attached in
 * `onReady`, detached in `onShutdown`) and drives the detector from the
 * persisted opt-in in [OpenAssistantPrefs]. Detections are verified by
 * [OpenAssistantHotwordDetectionService] before the framework delivers them
 * here, then the chat opens already listening (see [EXTRA_WAKE_LISTEN]).
 *
 * On hardware without an enrolled keyphrase model the framework reports
 * [WakeWordState.KEYPHRASE_UNSUPPORTED]/[WakeWordState.NEEDS_ENROLLMENT] and
 * nothing listens — the state is surfaced in Settings, never faked.
 */
object WakeWordController {
    /** The keyphrase the DSP listens for. */
    const val KEYPHRASE: String = "Hey Assistant"

    /** Intent extra: open the chat and start listening immediately. */
    const val EXTRA_WAKE_LISTEN: String = "com.vayunmathur.openassistant.WAKE_LISTEN"

    private const val TAG = "OA WakeWord"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainExecutor = Executor { r -> Handler(Looper.getMainLooper()).post(r) }

    private var interactionService: VoiceInteractionService? = null
    private var detector: AlwaysOnHotwordDetector? = null

    private val callback = object : AlwaysOnHotwordDetector.Callback() {
        override fun onAvailabilityChanged(status: Int) {
            val service = interactionService ?: return
            val state = WakeWordState.fromAvailability(status)
            Log.status(TAG, "hotword availability $status -> $state")
            persistState(service, state)
            if (state == WakeWordState.LISTENING) arm()
        }

        override fun onDetected(eventPayload: AlwaysOnHotwordDetector.EventPayload) {
            val service = interactionService ?: return
            Log.status(TAG, "wake word detected; opening chat listening")
            // Single-shot: re-armed by the next sync (settings toggle or VIS
            // rebind). The DSP stops after a trigger until startRecognition
            // is called again.
            runCatching { detector?.stopRecognition() }
            val intent = Intent(service, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_WAKE_LISTEN, true)
            }
            runCatching { service.startActivity(intent) }
                .onFailure { Log.error(TAG, "could not open chat on wake word", it) }
        }

        override fun onError() {
            val service = interactionService ?: return
            Log.status(TAG, "hotword detector error")
            persistState(service, WakeWordState.ERROR)
        }

        override fun onRecognitionPaused() {
            val service = interactionService ?: return
            persistState(service, WakeWordState.PAUSED)
        }

        override fun onRecognitionResumed() {
            val service = interactionService ?: return
            persistState(service, WakeWordState.LISTENING)
        }
    }

    /** Called from [OpenAssistantVoiceInteractionService.onReady]. */
    fun attach(service: VoiceInteractionService) {
        interactionService = service
        // Await hydration: in a fresh process the synchronous DataStore
        // mirror still reads defaults, which would sync as "off".
        scope.launch {
            val enabled = OpenAssistantPrefs.wakeWordEnabledAwait(service)
            if (interactionService === service) sync(service, enabled)
        }
    }

    /** Called from [OpenAssistantVoiceInteractionService.onShutdown]. */
    fun detach(service: VoiceInteractionService) {
        if (interactionService === service) {
            teardown()
            interactionService = null
        }
    }

    /**
     * Applies a settings toggle immediately when the voice-interaction
     * service is bound; otherwise the persisted pref is picked up at the
     * next `onReady`. The new value is threaded through explicitly — the
     * persisted write lands asynchronously and must not be re-read here.
     */
    fun onEnabledChanged(context: Context, enabled: Boolean) {
        scope.launch { OpenAssistantPrefs.setWakeWordEnabled(context, enabled) }
        val service = interactionService ?: return
        if (enabled) {
            sync(service, enabled = true)
        } else {
            teardown()
            persistState(service, WakeWordState.DISABLED)
        }
    }

    /** Creates or tears down the detector to match [enabled]. */
    private fun sync(service: VoiceInteractionService, enabled: Boolean) {
        if (!enabled) {
            teardown()
            persistState(service, WakeWordState.DISABLED)
            return
        }
        if (detector != null) {
            arm()
            return
        }
        persistState(service, WakeWordState.STARTING)
        detector = runCatching { createDetector(service) }
            .onFailure {
                Log.error(TAG, "could not create hotword detector", it)
                // MANAGE_HOTWORD_DETECTION is internal|preinstalled: a
                // non-preinstalled install can never hold it, and the
                // framework says so with a SecurityException in the chain.
                // Surface that honestly instead of a generic detector error.
                val denied = generateSequence(it as Throwable?) { e -> e.cause }
                    .any { e -> e is SecurityException }
                persistState(
                    service,
                    if (denied) WakeWordState.PERMISSION_DENIED else WakeWordState.ERROR,
                )
            }.getOrNull()
    }

    /**
     * Creates the detector via the `VoiceInteractionService` hotword factory.
     * That factory is `@SystemApi` on an otherwise-public class, so — the
     * same pattern `:updater` uses for hidden platform APIs — it is invoked
     * reflectively; the detector types themselves link against
     * `:library:aosp-stubs` and resolve to the framework classes at runtime.
     */
    private fun createDetector(service: VoiceInteractionService): AlwaysOnHotwordDetector {
        val method = VoiceInteractionService::class.java.getMethod(
            "createAlwaysOnHotwordDetector",
            String::class.java,
            Locale::class.java,
            PersistableBundle::class.java,
            android.os.SharedMemory::class.java,
            Executor::class.java,
            AlwaysOnHotwordDetector.Callback::class.java,
        )
        return method.invoke(
            service,
            KEYPHRASE,
            Locale.US,
            PersistableBundle(),
            null,
            mainExecutor,
            callback,
        ) as AlwaysOnHotwordDetector
    }

    /**
     * Builds the framework enrollment intent for the keyphrase, or null
     * when the platform found no enrollment application for it. This
     * app does not declare itself a framework enrollment application
     * (see the MANAGE_VOICE_KEYPHRASES note in the manifest), so on
     * this stack the result is null and Settings opens the enrollment
     * screen directly; a non-null result (a device with a real
     * enrollment application) is invoked with `startForegroundService`,
     * per the detector API's contract for manage intents.
     */
    fun createEnrollIntent(): Intent? {
        val current = detector ?: return null
        return runCatching {
            val method = current.javaClass.getMethod("createEnrollIntent")
            method.invoke(current) as? Intent
        }.onFailure { Log.error(TAG, "createEnrollIntent failed", it) }.getOrNull()
    }

    /**
     * Stores a model built by [KeyphraseEnrollment] for [samples]
     * through the voice-interaction service's KeyphraseModelManager (a
     * `@SystemApi` gated on `MANAGE_VOICE_KEYPHRASES`, invoked
     * reflectively like the detector factory). The caller must be the
     * active voice-interaction service holding that permission — both
     * true for this app on MAOS, where the permission still needs a
     * priv-app allowlist entry (see the MAOS notes in this change). On
     * success the framework notifies the detector, whose availability
     * flips to LISTENING and arms.
     */
    fun enrollKeyphrase(samples: List<ByteArray>, onResult: (Boolean) -> Unit) {
        val service = interactionService
        if (service == null) {
            Log.status(TAG, "enroll requested with no voice-interaction service bound")
            onResult(false)
            return
        }
        scope.launch {
            val ok = runCatching {
                val manager = VoiceInteractionService::class.java
                    .getMethod("createKeyphraseModelManager")
                    .invoke(service)
                val model = KeyphraseEnrollment.buildModel(samples)
                manager.javaClass
                    .getMethod(
                        "updateKeyphraseSoundModel",
                        android.hardware.soundtrigger.SoundTrigger.KeyphraseSoundModel::class.java,
                    ).invoke(manager, model)
                Log.status(TAG, "keyphrase model enrolled (id=${KeyphraseEnrollment.KEYPHRASE_ID})")
                true
            }.onFailure { Log.error(TAG, "keyphrase enrollment failed", it) }.getOrDefault(false)
            onResult(ok)
        }
    }

    /** Deletes the enrolled keyphrase model, if any. */
    fun unenrollKeyphrase(onResult: (Boolean) -> Unit) {
        val service = interactionService
        if (service == null) {
            onResult(false)
            return
        }
        scope.launch {
            val ok = runCatching {
                val manager = VoiceInteractionService::class.java
                    .getMethod("createKeyphraseModelManager")
                    .invoke(service)
                manager.javaClass
                    .getMethod("deleteKeyphraseSoundModel", Int::class.javaPrimitiveType, java.util.Locale::class.java)
                    .invoke(manager, KeyphraseEnrollment.KEYPHRASE_ID, KeyphraseEnrollment.LOCALE)
                true
            }.onFailure { Log.error(TAG, "keyphrase un-enrollment failed", it) }.getOrDefault(false)
            onResult(ok)
        }
    }

    /** Starts DSP recognition on an enrolled detector. */
    private fun arm() {
        val started = runCatching {
            detector?.startRecognition(AlwaysOnHotwordDetector.RECOGNITION_FLAG_NONE)
        }.getOrNull()
        Log.debug(TAG, "startRecognition -> $started")
    }

    private fun teardown() {
        runCatching { detector?.stopRecognition() }
        runCatching { detector?.destroy() }
        detector = null
    }

    private fun persistState(context: Context, state: WakeWordState) {
        scope.launch { OpenAssistantPrefs.setWakeWordState(context, state.name) }
    }
}
