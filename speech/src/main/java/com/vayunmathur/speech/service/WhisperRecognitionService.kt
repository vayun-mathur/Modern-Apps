package com.vayunmathur.speech.service

import android.Manifest
import android.content.ContextParams
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.speech.intents.RecognitionIntentContract
import com.vayunmathur.speech.platform.WhisperEngine
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * System speech-recognition service backed by offline **Whisper** (~99 languages, auto-detect).
 * When selected as the device's recognition service, any app using
 * [android.speech.SpeechRecognizer] transcribes fully on-device.
 *
 * Whisper is a whole-utterance model, not a streaming one. An **energy VAD** watches for pauses
 * in speech: at each short pause the audio-so-far is re-transcribed and delivered via
 * [Callback.partialResults]. A longer trailing silence, the client's stopListening, or a 29 s cap
 * ends the utterance and the final pass is delivered via [Callback.results]. Transcription runs on
 * a single background worker so the recording thread never stops draining the mic.
 */
open class WhisperRecognitionService : RecognitionService() {
    private val engineLazy = lazy { createEngine() }
    private val engine: WhisperEngine
        get() = engineLazy.value

    /** Factory so tests can substitute a fake engine; production uses the real one. */
    protected open fun createEngine(): WhisperEngine = WhisperEngine(applicationContext)

    private val activeSession = AtomicReference<RecognitionSession?>(null)

    @Volatile
    private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        // Warm up the model off the main thread so the first recognition does not stall on load.
        Thread(
            {
                if (destroyed) return@Thread
                @Suppress("TooGenericExceptionCaught")
                try {
                    engine.preload()
                } catch (e: Exception) {
                    Log.error(TAG, "Whisper preload thread failed", e)
                }
            },
            "whisper-preload",
        ).start()
    }

    override fun onStartListening(
        recognizerIntent: Intent,
        callback: Callback,
    ) {
        val request = RecognitionIntentContract.parse(recognizerIntent)
        if (activeSession.get() != null) {
            closeDescriptorQuietly(request.audioSource?.descriptor)
            safe { callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) }
            return
        }
        if (request.invalidAudioSource) {
            safe { callback.error(SpeechRecognizer.ERROR_AUDIO) }
            return
        }
        if (!engine.isModelPresent()) {
            closeDescriptorQuietly(request.audioSource?.descriptor)
            safe { callback.error(SpeechRecognizer.ERROR_SERVER) }
            return
        }
        val audioSource = request.audioSource
        var createdSession: RecognitionSession? = null
        val newSession: RecognitionSession =
            if (audioSource != null) {
                markAttributionContextHandled(callback)
                AudioSourceSession(
                    cb = callback,
                    lang = request.language,
                    audioSource = audioSource,
                    segmentedSession = request.segmentedSession,
                    engine = engine,
                    onComplete = { createdSession?.let(::clearSession) },
                    safe = { block -> safe(block) },
                )
            } else {
                Session(callback, request.language)
            }
        createdSession = newSession
        if (!activeSession.compareAndSet(null, newSession)) {
            newSession.cancel()
            safe { callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) }
            return
        }
        newSession.start()
    }

    override fun onStopListening(callback: Callback) {
        activeSession.get()?.requestStop()
    }

    override fun onCancel(callback: Callback) {
        activeSession.getAndSet(null)?.cancel()
    }

    override fun onDestroy() {
        destroyed = true
        activeSession.getAndSet(null)?.cancel()
        if (engineLazy.isInitialized()) {
            engine.close()
        }
        super.onDestroy()
    }

    private fun clearSession(s: RecognitionSession) {
        activeSession.compareAndSet(s, null)
    }

    /**
     * Marks attribution as handled for `EXTRA_AUDIO_SOURCE` sessions so Android's
     * [RecognitionService] does not demand live `RECORD_AUDIO` data delivery when the service
     * is only reading caller-supplied PCM bytes instead of opening the microphone.
     */
    private fun markAttributionContextHandled(callback: Callback) {
        val source =
            try {
                callback.callingAttributionSource
            } catch (e: IllegalStateException) {
                Log.debug(TAG, "Attribution source unavailable", e)
                null
            } ?: return
        try {
            createContext(
                ContextParams
                    .Builder()
                    .setNextAttributionSource(source)
                    .build(),
            )
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG, "Attribution context creation skipped", e)
        } catch (e: IllegalStateException) {
            Log.debug(TAG, "Attribution context creation skipped", e)
        } catch (e: SecurityException) {
            Log.debug(TAG, "Attribution context creation skipped", e)
        }
    }

    private fun closeDescriptorQuietly(descriptor: ParcelFileDescriptor?) {
        if (descriptor == null) return
        try {
            descriptor.close()
        } catch (e: IOException) {
            Log.debug(TAG, "Failed closing rejected audio source descriptor", e)
        }
    }

    /** One microphone recognition session: records, VADs for pauses, transcribes. */
    private inner class Session(
        private val cb: Callback,
        private val lang: String?,
    ) : RecognitionSession {
        private val chunks = ArrayList<ShortArray>()

        @Volatile
        private var running = false

        @Volatile
        private var userStopped = false

        @Volatile
        private var cancelled = false

        private val recordLock = Any()

        @Volatile
        private var record: AudioRecord? = null

        @Volatile
        private var thread: Thread? = null

        // All Whisper calls (partials + final) run here, one at a time, so the engine
        // stays single-threaded while the recording thread keeps draining the mic.
        private val transcribeExec =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "whisper-transcribe").apply { isDaemon = true }
            }

        @Volatile
        private var partialPending = false

        override fun start() {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                finishError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                return
            }
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
            if (minBuf <= 0) {
                finishError(SpeechRecognizer.ERROR_AUDIO)
                return
            }
            // Broad catch is deliberate: AudioRecord's constructor throws undocumented
            // RuntimeExceptions (not just IllegalArgumentException) on bad state.
            @Suppress("TooGenericExceptionCaught")
            val rec =
                try {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE,
                        CHANNEL,
                        ENCODING,
                        maxOf(minBuf, SAMPLE_RATE * 2),
                    )
                } catch (e: Exception) {
                    Log.error(TAG, "AudioRecord init failed", e)
                    null
                }
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                rec?.release()
                finishError(SpeechRecognizer.ERROR_AUDIO)
                return
            }
            record = rec
            running = true
            safe { cb.readyForSpeech(Bundle()) }
            try {
                rec.startRecording()
            } catch (e: IllegalStateException) {
                Log.error(TAG, "startRecording failed", e)
                finishError(SpeechRecognizer.ERROR_AUDIO)
                return
            } catch (e: SecurityException) {
                Log.error(TAG, "startRecording failed", e)
                finishError(SpeechRecognizer.ERROR_AUDIO)
                return
            }
            thread = Thread({ loop() }, "whisper-record").apply { start() }
        }

        override fun requestStop() {
            userStopped = true
        }

        override fun cancel() {
            cancelled = true
            running = false
            releaseRecord()
            thread?.interrupt()
            transcribeExec.shutdownNow()
        }

        // The recording thread is unsupervised and the platform audio layer throws
        // undocumented RuntimeExceptions; any failure here is a dead microphone,
        // so the catch stays broad by design.
        @Suppress("TooGenericExceptionCaught")
        private fun loop() {
            val chunk = ShortArray(SAMPLE_RATE / 10) // 100 ms
            val state = VadState()
            try {
                while (running && pumpOnce(chunk, state)) {
                    // All work happens in pumpOnce; an empty body keeps the loop to one jump.
                }
            } catch (e: Exception) {
                if (!cancelled && !state.errorReported) {
                    Log.error(TAG, "recording loop failed", e)
                    state.errorReported = true
                    finishError(SpeechRecognizer.ERROR_AUDIO)
                }
                return
            }
            if (cancelled || state.noMatchReported || state.errorReported) return
            finishAndTranscribe(state.speechStarted)
        }

        /** Submit transcription work; a submit racing cancel's shutdown is a no-op. */
        private fun submitTranscription(block: () -> Unit) {
            try {
                transcribeExec.execute(block)
            } catch (e: RejectedExecutionException) {
                Log.status(TAG, "transcription task skipped after executor shutdown", e)
            }
        }

        /**
         * One loop iteration: drain a chunk, fold it into the VAD and maybe emit a partial.
         * True keeps recording; false exits to the final transcription.
         */
        private fun pumpOnce(
            chunk: ShortArray,
            state: VadState,
        ): Boolean {
            val n = readChunk(chunk) ?: return false
            if (n <= 0) {
                // A failed read advances no audio clock, so none of the VAD
                // timeouts can fire. Tolerate transient glitches but abort a
                // dead microphone instead of spinning forever holding it.
                state.consecutiveReadErrors++
                if (state.consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                    finishError(SpeechRecognizer.ERROR_AUDIO)
                    state.errorReported = true
                    return false
                }
                return true
            }
            state.consecutiveReadErrors = 0
            appendAudio(chunk, n, state)
            updateVad(state)
            maybeEmitPartial(state)
            return !shouldFinish(state)
        }

        /**
         * One 100 ms read. Null ends the session (cancelled); non-positive (without cancel)
         * means keep draining — the caller skips the iteration.
         */
        private fun readChunk(chunk: ShortArray): Int? {
            val n = record?.read(chunk, 0, chunk.size) ?: -1
            if (n > 0) return n
            return if (cancelled) null else n
        }

        private fun appendAudio(
            chunk: ShortArray,
            n: Int,
            state: VadState,
        ) {
            chunks.add(chunk.copyOf(n))
            val chunkMs = n * 1000 / SAMPLE_RATE
            state.totalMs += chunkMs
            state.lastChunkMs = chunkMs
            state.lastRms = rms(chunk, n)
            safe { cb.rmsChanged(rmsToDb(state.lastRms)) }
        }

        /** Fold the latest chunk into speech/silence tracking. */
        private fun updateVad(state: VadState) {
            if (state.lastRms > SPEECH_RMS) {
                if (!state.began) {
                    safe { cb.beginningOfSpeech() }
                    state.began = true
                }
                state.speechStarted = true
                state.silenceMs = 0
                // New speech since last partial -> allow the next pause to fire.
                state.partialArmed = true
            } else if (state.speechStarted) {
                state.silenceMs += state.lastChunkMs
            }
        }

        /** VAD pause -> emit a partial for the audio so far (phrase boundary). */
        private fun maybeEmitPartial(state: VadState) {
            if (!isPartialDue(state)) return
            state.partialArmed = false
            partialPending = true
            val snapshot = flatten()
            submitTranscription {
                val text =
                    try {
                        engine.transcribe(snapshot, lang)?.trim()
                    } finally {
                        partialPending = false
                    }
                if (!cancelled && !text.isNullOrBlank()) {
                    safe {
                        cb.partialResults(
                            Bundle().apply {
                                putStringArrayList(
                                    SpeechRecognizer.RESULTS_RECOGNITION,
                                    arrayListOf(text),
                                )
                            },
                        )
                    }
                }
            }
        }

        private fun isPartialDue(state: VadState): Boolean =
            state.speechStarted &&
                state.partialArmed &&
                !partialPending &&
                state.silenceMs in PARTIAL_SILENCE_MS until END_SILENCE_MS

        /**
         * Terminal conditions for the recording loop. True exits the loop (the caller then
         * transcribes): user stop, end-of-utterance silence, or the 29 s cap. A no-speech
         * timeout reports no-match itself and also exits.
         */
        private fun shouldFinish(state: VadState): Boolean {
            if (cancelled) return true
            if (userStopped) return true
            if (state.speechStarted && state.silenceMs >= END_SILENCE_MS) return true
            if (state.totalMs >= MAX_MS) return true
            if (!state.speechStarted && state.totalMs >= NO_SPEECH_MS) {
                finishNoMatch()
                state.noMatchReported = true
                return true
            }
            return false
        }

        /** Mutable VAD/loop progress, threaded through the extracted loop helpers. */
        private inner class VadState {
            var speechStarted = false
            var began = false
            var silenceMs = 0
            var totalMs = 0
            var lastChunkMs = 0
            var lastRms = 0.0

            // Fire at most one partial per pause: armed by any speech, disarmed on fire.
            var partialArmed = false

            /** Set when the no-speech timeout already reported no-match for this session. */
            var noMatchReported = false

            /** Consecutive AudioRecord read failures; reset by every good chunk. */
            var consecutiveReadErrors = 0

            /** Set when a dead microphone already reported ERROR_AUDIO for this session. */
            var errorReported = false
        }

        private fun finishAndTranscribe(speechStarted: Boolean) {
            releaseRecord()
            safe { cb.endOfSpeech() }
            if (!speechStarted) {
                finishNoMatch()
                return
            }
            val audio = flatten()
            // Queue the final pass behind any in-flight partial so the engine is only ever
            // touched by one thread; this is the last task submitted.
            submitTranscription {
                val text = engine.transcribe(audio, lang)?.trim()
                if (cancelled) return@submitTranscription
                if (text.isNullOrBlank()) {
                    finishNoMatch()
                    return@submitTranscription
                }
                val b =
                    Bundle().apply {
                        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
                        putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(1f))
                    }
                clearSession(this)
                safe { cb.results(b) }
            }
            transcribeExec.shutdown()
        }

        private fun flatten(): ShortArray {
            val total = chunks.sumOf { it.size }
            val out = ShortArray(total)
            var o = 0
            for (c in chunks) {
                System.arraycopy(c, 0, out, o, c.size)
                o += c.size
            }
            return out
        }

        private fun finishNoMatch() {
            releaseRecord()
            transcribeExec.shutdownNow()
            clearSession(this)
            safe { cb.error(SpeechRecognizer.ERROR_NO_MATCH) }
        }

        private fun finishError(code: Int) {
            releaseRecord()
            transcribeExec.shutdownNow()
            clearSession(this)
            safe { cb.error(code) }
        }

        private fun releaseRecord() {
            running = false
            val rec =
                synchronized(recordLock) {
                    record.also { record = null }
                } ?: return
            try {
                rec.stop()
            } catch (e: IllegalStateException) {
                Log.status(TAG, "AudioRecord stop skipped", e)
            }
            try {
                rec.release()
            } catch (e: IllegalStateException) {
                Log.error(TAG, "AudioRecord release failed", e)
            }
        }
    }

    private inline fun safe(block: () -> Unit) {
        try {
            block()
        } catch (e: RemoteException) {
            Log.status(TAG, "recognition callback IPC failed", e)
        } catch (e: SecurityException) {
            Log.error(TAG, "recognition callback rejected", e)
        } catch (e: IllegalStateException) {
            Log.status(TAG, "recognition callback in invalid state", e)
        }
    }

    private fun rms(
        buf: ShortArray,
        n: Int,
    ): Double {
        var sum = 0.0
        for (i in 0 until n) {
            val v = buf[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / n)
    }

    private fun rmsToDb(rms: Double): Float =
        (DB_SCALE * log10(rms + RMS_FLOOR)).toFloat().coerceIn(MIN_DB, MAX_DB) / DB_DIVISOR

    /** Shared constants and helpers for WhisperRecognitionService. */
    companion object {
        private const val TAG = "WhisperRecognition"
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val SPEECH_RMS = 500.0 // 16-bit RMS above this counts as speech
        private const val PARTIAL_SILENCE_MS = 350 // a pause this long -> emit a partial
        private const val END_SILENCE_MS = 1000 // trailing silence that ends the utterance
        private const val NO_SPEECH_MS = 8000 // give up if nothing is said
        private const val MAX_MS = 29000 // Whisper handles <= 30 s

        /**
         * Consecutive failed AudioRecord reads before the session gives up
         * with ERROR_AUDIO. Failed reads advance no audio clock, so without
         * this bound a dead microphone spins the recording loop forever.
         */
        private const val MAX_CONSECUTIVE_READ_ERRORS = 50

        /** dB scale factor for the UI meter. */
        private const val DB_SCALE = 10.0

        /** Floor keeping silence at 0 dB rather than -infinity. */
        private const val RMS_FLOOR = 1.0

        /** Meter floor in dB. */
        private const val MIN_DB = 0f

        /** Meter ceiling in dB. */
        private const val MAX_DB = 30f

        /** Maps the 0..30 dB range onto roughly 0..10 for the UI meter. */
        private const val DB_DIVISOR = 3f
    }
}
