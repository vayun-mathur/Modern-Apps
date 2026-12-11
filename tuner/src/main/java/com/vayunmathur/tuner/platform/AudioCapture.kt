package com.vayunmathur.tuner.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import androidx.annotation.RequiresPermission
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Why capture stopped, so the screen can say something specific. */
enum class CaptureFailure { NO_PERMISSION, UNAVAILABLE }

private sealed interface OpenResult {
    data class Opened(
        val record: AudioRecord,
    ) : OpenResult

    data class Failed(
        val failure: CaptureFailure,
    ) : OpenResult
}

/**
 * Microphone capture into a lock-free-enough ring buffer, with the settings a tuner needs.
 *
 * The source selection is the part that matters most, and getting it wrong is not recoverable
 * downstream: `MIC` and `VOICE_COMMUNICATION` run AGC, noise suppression and - fatally - a
 * high-pass filter around 80-100 Hz for voice, which removes the entire fundamental of a
 * guitar's low E. `UNPROCESSED` first, then `VOICE_RECOGNITION`, then `CAMCORDER`.
 *
 * 48 kHz because it is the native rate on effectively every modern Android device; asking for
 * 44 100 forces a resampler in the HAL with its own passband ripple and, worse, an unknown rate
 * offset. Float encoding avoids a 16-bit quantisation floor on a note's quiet decay tail.
 */
class AudioCapture(
    private val context: Context,
) {
    private val lock = Any()
    private val ring = DoubleArray(CAPACITY)
    private var writeIndex = 0
    private var total = 0L

    /** Samples captured since this instance started. */
    val capturedSamples: Long get() = synchronized(lock) { total }

    /**
     * Copies the most recent `into.size` samples. Returns false while the buffer is still
     * filling, so the caller shows "listening" rather than analysing zeros.
     */
    fun copyLatest(into: DoubleArray): Boolean =
        synchronized(lock) {
            if (total < into.size || into.size > CAPACITY) return false
            var index = (writeIndex - into.size + CAPACITY) % CAPACITY
            for (i in into.indices) {
                into[i] = ring[index]
                index++
                if (index == CAPACITY) index = 0
            }
            true
        }

    /**
     * Opens the microphone and emits once per [hopSamples] captured. Closes it on cancellation -
     * there is no reason for a foreground service here, and an open microphone is the one part
     * of this app with a real battery cost.
     *
     * Runs audio opening, effect setup, and teardown on [Dispatchers.IO] so blocking `AudioRecord`
     * IPC and reader-thread joins never touch the main thread.
     */
    fun frames(hopSamples: Int): Flow<Result<Unit>> {
        require(hopSamples > 0) { "hopSamples must be positive: $hopSamples" }
        return callbackFlow {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                failAndClose(CaptureFailure.NO_PERMISSION)
                return@callbackFlow
            }
            val record =
                when (val opened = open()) {
                    is OpenResult.Opened -> opened.record
                    is OpenResult.Failed -> {
                        failAndClose(opened.failure)
                        return@callbackFlow
                    }
                }
            resetRing()
            val effects = disableVoiceProcessing(record.audioSessionId)
            val running = AtomicBoolean(true)
            val reader =
                thread(name = "tuner-capture", isDaemon = true) {
                    runReaderLoop(record, hopSamples, running)
                }

            awaitClose {
                running.set(false)
                teardown(record, reader, effects)
            }
        }.flowOn(Dispatchers.IO)
    }

    private fun ProducerScope<Result<Unit>>.runReaderLoop(
        record: AudioRecord,
        hopSamples: Int,
        running: AtomicBoolean,
    ) {
        val chunk = FloatArray(hopSamples)
        val shorts = ShortArray(if (record.audioFormat == AudioFormat.ENCODING_PCM_FLOAT) 0 else hopSamples)
        val startFailure = startRecording(record)
        if (startFailure != null) {
            failAndClose(startFailure)
            return
        }
        while (running.get()) {
            val read = readIntoChunk(record, chunk, shorts)
            if (read == READ_SECURITY_ERROR) {
                failAndClose(CaptureFailure.NO_PERMISSION)
                return
            }
            if (read < 0) {
                if (running.get()) {
                    Log.error(TAG, "AudioRecord.read failed with error $read")
                    failAndClose(CaptureFailure.UNAVAILABLE)
                }
                return
            }
            if (read == 0) {
                if (!running.get()) return
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.error(TAG, "AudioRecord stopped unexpectedly during capture")
                    failAndClose(CaptureFailure.UNAVAILABLE)
                    return
                }
                continue
            }
            append(chunk, read)
            trySend(Result.success(Unit))
        }
    }

    private fun startRecording(record: AudioRecord): CaptureFailure? =
        try {
            record.startRecording()
            null
        } catch (t: IllegalStateException) {
            Log.error(TAG, "startRecording failed", t)
            CaptureFailure.UNAVAILABLE
        } catch (t: SecurityException) {
            Log.error(TAG, "startRecording denied", t)
            CaptureFailure.NO_PERMISSION
        }

    private fun readIntoChunk(
        record: AudioRecord,
        chunk: FloatArray,
        shorts: ShortArray,
    ): Int =
        try {
            if (shorts.isEmpty()) {
                record.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
            } else {
                val n = record.read(shorts, 0, shorts.size)
                for (i in 0 until maxOf(n, 0)) chunk[i] = shorts[i] / PCM16_SCALE
                n
            }
        } catch (t: IllegalStateException) {
            Log.error(TAG, "AudioRecord.read illegal state", t)
            AudioRecord.ERROR_INVALID_OPERATION
        } catch (t: SecurityException) {
            Log.error(TAG, "AudioRecord.read security failure", t)
            READ_SECURITY_ERROR
        }

    private fun teardown(
        record: AudioRecord,
        reader: Thread,
        effects: List<AudioEffect>,
    ) {
        try {
            // Stop before join so a blocking read() wakes up immediately instead of
            // risking a concurrent release() after JOIN_TIMEOUT_MS.
            runCatching { record.stop() }
                .onFailure { Log.status(TAG, "AudioRecord.stop failed during teardown", it) }
            try {
                reader.join(JOIN_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.status(TAG, "Interrupted while joining capture reader thread", e)
            }
        } finally {
            runCatching { record.release() }
                .onFailure { Log.status(TAG, "AudioRecord.release failed during teardown", it) }
            effects.forEach { effect ->
                runCatching { effect.release() }
                    .onFailure { Log.status(TAG, "AudioEffect.release failed during teardown", it) }
            }
        }
    }

    private fun ProducerScope<Result<Unit>>.failAndClose(failure: CaptureFailure) {
        trySend(Result.failure(CaptureException(failure)))
        close()
    }

    private fun resetRing() =
        synchronized(lock) {
            writeIndex = 0
            total = 0L
            ring.fill(0.0)
        }

    private fun append(
        chunk: FloatArray,
        count: Int,
    ) = synchronized(lock) {
        for (i in 0 until count) {
            ring[writeIndex] = chunk[i].toDouble()
            writeIndex++
            if (writeIndex == CAPACITY) writeIndex = 0
        }
        total += count
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun open(): OpenResult {
        val sources = candidateSources()
        val encodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        for (audioSource in sources) {
            for (encoding in encodings) {
                when (val attempt = tryOpen(audioSource, encoding)) {
                    is OpenResult.Opened -> return attempt
                    is OpenResult.Failed -> {
                        if (attempt.failure == CaptureFailure.NO_PERMISSION) return attempt
                    }
                }
            }
        }
        return OpenResult.Failed(CaptureFailure.UNAVAILABLE)
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun tryOpen(
        audioSource: Int,
        encoding: Int,
    ): OpenResult {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, encoding)
        if (minimum <= 0) return OpenResult.Failed(CaptureFailure.UNAVAILABLE)
        val record =
            try {
                AudioRecord(audioSource, SAMPLE_RATE, CHANNEL, encoding, minimum * BUFFER_MULTIPLIER)
            } catch (t: IllegalArgumentException) {
                Log.error(TAG, "AudioRecord init failed for source $audioSource encoding $encoding", t)
                return OpenResult.Failed(CaptureFailure.UNAVAILABLE)
            } catch (t: UnsupportedOperationException) {
                Log.error(TAG, "AudioRecord unsupported for source $audioSource encoding $encoding", t)
                return OpenResult.Failed(CaptureFailure.UNAVAILABLE)
            } catch (t: SecurityException) {
                Log.error(TAG, "AudioRecord denied for source $audioSource encoding $encoding", t)
                return OpenResult.Failed(CaptureFailure.NO_PERMISSION)
            }
        if (record.state == AudioRecord.STATE_INITIALIZED) {
            // Read the source back off the stream instead of trusting what we asked for, so a
            // platform substituting a processed source at least shows up in the log.
            if (record.audioSource != MediaRecorder.AudioSource.UNPROCESSED) {
                Log.status(
                    TAG,
                    "UNPROCESSED unavailable, capturing with source ${record.audioSource} - " +
                        "a voice high-pass may attenuate everything below ~100 Hz",
                )
            }
            return OpenResult.Opened(record)
        }
        runCatching { record.release() }
            .onFailure { Log.status(TAG, "Failed to release uninitialized AudioRecord", it) }
        return OpenResult.Failed(CaptureFailure.UNAVAILABLE)
    }

    private fun candidateSources(): IntArray {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val unprocessed =
            manager?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return if (unprocessed) {
            intArrayOf(
                MediaRecorder.AudioSource.UNPROCESSED,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.CAMCORDER,
            )
        } else {
            intArrayOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.CAMCORDER,
            )
        }
    }

    /** Some platforms attach these to the session regardless of the source; turn them off. */
    private fun disableVoiceProcessing(sessionId: Int): List<AudioEffect> {
        val effects = mutableListOf<AudioEffect>()
        disableEffect("AcousticEchoCanceler", AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler.create(sessionId)
        }?.also(effects::add)
        disableEffect("NoiseSuppressor", NoiseSuppressor.isAvailable()) {
            NoiseSuppressor.create(sessionId)
        }?.also(effects::add)
        disableEffect("AutomaticGainControl", AutomaticGainControl.isAvailable()) {
            AutomaticGainControl.create(sessionId)
        }?.also(effects::add)
        return effects
    }

    private fun disableEffect(
        name: String,
        available: Boolean,
        create: () -> AudioEffect?,
    ): AudioEffect? {
        if (!available) return null
        return runCatching {
            create()?.apply { enabled = false }
        }.onFailure {
            Log.status(TAG, "could not detach $name", it)
        }.getOrNull()
    }

    /** Shared constants and helpers for AudioCapture. */
    companion object {
        /** Native rate on effectively every modern device. Never resample. */
        const val SAMPLE_RATE = 48_000

        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO

        /** ~1.4 s, comfortably more than the 786 ms bottom-octave CQT kernel. */
        private const val CAPACITY = 1 shl 16

        private const val BUFFER_MULTIPLIER = 4
        private const val JOIN_TIMEOUT_MS = 500L
        private const val PCM16_SCALE = 32_768f
        private const val READ_SECURITY_ERROR = Int.MIN_VALUE
        private const val TAG = "AudioCapture"
    }
}

/** Carries a [CaptureFailure] out of the capture flow. */
class CaptureException(
    val failure: CaptureFailure,
) : Exception(failure.name)
