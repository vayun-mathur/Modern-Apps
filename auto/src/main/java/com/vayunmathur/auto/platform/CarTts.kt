package com.vayunmathur.auto.platform

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vayunmathur.library.log.Log
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Speaks notification text on the car speakers through the system sink (ch4).
 *
 * The platform [TextToSpeech] engine synthesizes to a WAV file on a
 * background thread; the sink unwraps it ([AudioCodec.stripWavToPcm16Mono])
 * and frames it as 0x0000 bulk. Synthesis is fire-and-forget: a missing
 * engine, a failed file or an overlong utterance drops with a count, never a
 * crash and never a block of the caller.
 *
 * Owns its own thread -- never the pump thread, never the sink's audio
 * thread. The only thing shared is the sink's thread-safe [AudioSinkChannel.feedWav].
 */
class CarTts(
    context: Context,
    private val systemSink: () -> AudioSinkChannel?,
    /**
     * The ch3 guidance owner, when its channel has opened. The TTS session
     * owns the guidance stream lifecycle: [start] arms it (the CONFIG
     * confirm starts it) and [stop] parks it; with no owner the guidance
     * channel stays claim-then-idle. Read per call -- the owner appears on
     * the ch3 grant, after the session starts.
     */
    private val guidance: () -> GuidanceChannel? = { null },
    private val onEvent: (AudioEvent) -> Unit = {},
) {
    private val appContext = context.applicationContext

    private var thread: HandlerThread? = null

    @Volatile
    private var handler: Handler? = null

    @Volatile
    private var engine: TextToSpeech? = null

    @Volatile
    private var engineReady = false

    fun start() {
        if (thread != null) return
        val worker = HandlerThread("ma-auto-tts").also { it.start() }
        thread = worker
        handler = Handler(worker.looper)
        handler?.post {
            engine =
                TextToSpeech(appContext) { status ->
                    engineReady = status == TextToSpeech.SUCCESS
                    if (engineReady) {
                        engine?.language = Locale.getDefault()
                        engine?.setOnUtteranceProgressListener(progressListener)
                    } else {
                        Log.status(TAG, "tts engine unavailable (status $status)")
                    }
                }
        }
        // Owns the guidance stream: arms it now (a no-op until the ch3 owner
        // exists and confirms -- see GuidanceChannel), so guidance audio has
        // a live sink for the whole session instead of a parked one.
        guidance()?.startStream()
    }

    /** Reads [text] aloud on the car speakers. Fire-and-forget, invoking [onFinished] when done or dropped. */
    fun speak(
        text: String,
        onFinished: (() -> Unit)? = null,
    ) {
        val target =
            handler ?: run {
                onFinished?.invoke()
                return
            }
        val snapshot = text.take(MAX_CHARS)
        target.post { synthesize(snapshot, onFinished) }
    }

    fun stop() {
        // Parks the guidance stream with the session; the channel itself
        // stays open and idle until teardown releases it.
        runCatching { guidance()?.stopStream() }
        val leftover =
            synchronized(pending) {
                pending.values.toList().also { pending.clear() }
            }
        val leftoverCallbacks =
            synchronized(pending) {
                completionCallbacks.values.toList().also { completionCallbacks.clear() }
            }
        leftover.forEach { runCatching { it.file.delete() } }
        leftoverCallbacks.forEach { runCatching { it.invoke() } }
        handler?.removeCallbacksAndMessages(null)
        handler?.post {
            runCatching {
                engine?.stop()
                engine?.shutdown()
            }
            engine = null
            engineReady = false
        }
        thread?.quitSafely()
        thread = null
        handler = null
    }

    private fun synthesize(
        text: String,
        onFinished: (() -> Unit)?,
    ) {
        val tts = engine
        if (!engineReady || tts == null) {
            Log.dev(TAG, "dropping ${text.length} chars; tts not ready")
            onEvent(AudioEvent.TtsDropped("engine-unready"))
            onFinished?.invoke()
            return
        }
        val sink =
            systemSink() ?: run {
                Log.dev(TAG, "dropping ${text.length} chars; no system sink")
                onEvent(AudioEvent.TtsDropped("no-sink"))
                onFinished?.invoke()
                return
            }
        val file = File(appContext.cacheDir, "maauto-tts-${UUID.randomUUID()}.wav")
        val utteranceId = file.name
        // Register under lock BEFORE synthesizeToFile so a fast or synchronous
        // binder callback (onDone/onError) cannot race and miss the entry.
        synchronized(pending) {
            pending[utteranceId] = PendingUtterance(sink, file)
            if (onFinished != null) completionCallbacks[utteranceId] = onFinished
        }
        val queued = tts.synthesizeToFile(text, null, file, utteranceId)
        if (queued != TextToSpeech.SUCCESS) {
            synchronized(pending) {
                pending.remove(utteranceId)
                completionCallbacks.remove(utteranceId)
            }
            Log.status(TAG, "tts synthesize failed ($queued)")
            runCatching { file.delete() }
            onEvent(AudioEvent.TtsDropped("synthesize-failed"))
            onFinished?.invoke()
            return
        }
    }

    private data class PendingUtterance(
        val sink: AudioSinkChannel,
        val file: File,
    )

    private val pending = mutableMapOf<String, PendingUtterance>()
    private val completionCallbacks = mutableMapOf<String, () -> Unit>()

    private val progressListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                val (pendingUtterance, onFinished) =
                    synchronized(pending) {
                        pending.remove(utteranceId) to completionCallbacks.remove(utteranceId)
                    }
                if (pendingUtterance == null) {
                    runCatching { onFinished?.invoke() }
                    return
                }
                try {
                    val fileLength = pendingUtterance.file.length()
                    if (fileLength > MAX_WAV_BYTES) {
                        runCatching { pendingUtterance.file.delete() }
                        Log.status(TAG, "dropping oversized tts wav ($fileLength B)")
                        onEvent(AudioEvent.TtsDropped("oversized"))
                        return
                    }
                    val wav = runCatching { pendingUtterance.file.readBytes() }.getOrNull()
                    runCatching { pendingUtterance.file.delete() }
                    if (wav == null) {
                        onEvent(AudioEvent.TtsDropped("read-failed"))
                        return
                    }
                    pendingUtterance.sink.feedWav(wav)
                } finally {
                    runCatching { onFinished?.invoke() }
                }
            }

            override fun onError(utteranceId: String?) {
                val (item, onFinished) =
                    synchronized(pending) {
                        pending.remove(utteranceId) to completionCallbacks.remove(utteranceId)
                    }
                item?.let { runCatching { it.file.delete() } }
                runCatching { onFinished?.invoke() }
                Log.status(TAG, "tts utterance $utteranceId failed")
                onEvent(AudioEvent.TtsDropped("utterance-error"))
            }

            override fun onStop(
                utteranceId: String?,
                interrupted: Boolean,
            ) {
                val (item, onFinished) =
                    synchronized(pending) {
                        pending.remove(utteranceId) to completionCallbacks.remove(utteranceId)
                    }
                item?.let { runCatching { it.file.delete() } }
                runCatching { onFinished?.invoke() }
            }
        }

    private companion object {
        const val TAG = "MaAuto.Tts"

        /** A utterance longer than this is trimmed: car TTS is prompts, not chapters. */
        const val MAX_CHARS = 400

        /** Upper bound on a synthesized WAV file read into memory (4 MiB). */
        const val MAX_WAV_BYTES = 4L * 1024L * 1024L
    }
}
