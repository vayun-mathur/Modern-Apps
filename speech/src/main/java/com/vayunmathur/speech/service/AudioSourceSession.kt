package com.vayunmathur.speech.service

import android.os.Build
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.speech.intents.AudioSourceConfig
import com.vayunmathur.speech.platform.PcmStreamConverter
import com.vayunmathur.speech.platform.WhisperEngine
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Internal session contract shared by microphone and external audio-source recognition sessions. */
internal interface RecognitionSession {
    fun start()

    fun requestStop()

    fun cancel()
}

/**
 * Recognition session backed by a caller-supplied PCM descriptor (`EXTRA_AUDIO_SOURCE`).
 *
 * Streams PCM from the descriptor in bounded <=29 s chunks (splitting at quiet pauses between
 * 20 s and 29 s so long recordings stay within Whisper's 30 s encoder window without cutting
 * words in half or holding unbounded audio in RAM). Never opens the microphone.
 */
internal class AudioSourceSession(
    private val cb: RecognitionService.Callback,
    private val lang: String?,
    private val audioSource: AudioSourceConfig,
    private val segmentedSession: Boolean,
    private val engine: WhisperEngine,
    private val onComplete: () -> Unit,
    private val safe: (() -> Unit) -> Unit,
) : RecognitionSession {
    @Volatile
    private var running = false

    @Volatile
    private var userStopped = false

    @Volatile
    private var cancelled = false

    @Volatile
    private var thread: Thread? = null

    private val descriptorClosed = AtomicBoolean(false)

    private var pending = ShortArray(INITIAL_BUFFER_SAMPLES)
    private var pendingLen = 0
    private var totalSamples = 0L

    private class StreamState {
        var began = false
        val segments = mutableListOf<String>()
    }

    override fun start() {
        running = true
        safe { cb.readyForSpeech(Bundle()) }
        thread =
            Thread({ runLoop() }, "whisper-audio-source").apply {
                isDaemon = true
                start()
            }
    }

    override fun requestStop() {
        userStopped = true
    }

    override fun cancel() {
        cancelled = true
        running = false
        closeDescriptorQuietly()
        thread?.interrupt()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runLoop() {
        val state = StreamState()
        val converter =
            PcmStreamConverter(
                sampleRate = audioSource.sampleRate,
                channelCount = audioSource.channelCount,
                encoding = audioSource.encoding,
            )
        try {
            FileInputStream(audioSource.descriptor.fileDescriptor).use { input ->
                readStream(input, converter, state)
            }
            if (cancelled) return
            if (pendingLen > 0) {
                val tail = pending.copyOf(pendingLen)
                pendingLen = 0
                transcribeChunk(tail, state)
            }
            if (cancelled) return
            safe { cb.endOfSpeech() }
            deliverTerminal(state)
        } catch (e: IOException) {
            if (cancelled) return
            if (userStopped && state.segments.isNotEmpty()) {
                safe { cb.endOfSpeech() }
                deliverTerminal(state)
            } else {
                Log.error(TAG, "EXTRA_AUDIO_SOURCE read failed", e)
                failWithError(SpeechRecognizer.ERROR_AUDIO)
            }
        } catch (e: Exception) {
            if (cancelled) return
            Log.error(TAG, "EXTRA_AUDIO_SOURCE session failed", e)
            failWithError(SpeechRecognizer.ERROR_AUDIO)
        } finally {
            running = false
            closeDescriptorQuietly()
        }
    }

    private fun readStream(
        input: FileInputStream,
        converter: PcmStreamConverter,
        state: StreamState,
    ) {
        val raw = ByteArray(READ_BUFFER_BYTES)
        var eof = false
        while (shouldContinueReading(eof)) {
            val read = input.read(raw)
            if (read < 0) {
                eof = true
            } else if (read > 0) {
                val pcm = converter.process(raw, read)
                if (pcm.isNotEmpty()) {
                    appendSamples(pcm)
                    drainFullChunks(state)
                }
            }
        }
    }

    private fun shouldContinueReading(eof: Boolean): Boolean =
        !eof && running && !userStopped && totalSamples < MAX_TOTAL_SAMPLES

    private fun appendSamples(pcm: ShortArray) {
        val remainingCap = (MAX_TOTAL_SAMPLES - totalSamples).coerceAtLeast(0L).toInt()
        val toCopy = minOf(pcm.size, remainingCap)
        if (toCopy <= 0) return
        ensurePendingCapacity(pendingLen + toCopy)
        System.arraycopy(pcm, 0, pending, pendingLen, toCopy)
        pendingLen += toCopy
        totalSamples += toCopy.toLong()
    }

    private fun ensurePendingCapacity(required: Int) {
        if (required <= pending.size) return
        var next = pending.size
        while (next < required) {
            next *= 2
        }
        pending = pending.copyOf(next)
    }

    private fun drainFullChunks(state: StreamState) {
        while (pendingLen >= MAX_CHUNK_SAMPLES && !cancelled) {
            val splitAt =
                PcmStreamConverter.findBestSplitIndex(
                    samples = pending,
                    length = pendingLen,
                    minSplit = MIN_SPLIT_SAMPLES,
                    maxSplit = MAX_CHUNK_SAMPLES,
                )
            val chunk = pending.copyOf(splitAt)
            val tailLen = pendingLen - splitAt
            if (tailLen > 0) {
                System.arraycopy(pending, splitAt, pending, 0, tailLen)
            }
            pendingLen = tailLen
            transcribeChunk(chunk, state)
        }
    }

    private fun transcribeChunk(
        chunk: ShortArray,
        state: StreamState,
    ) {
        if (cancelled || chunk.isEmpty()) return
        val rms = PcmStreamConverter.windowRms(chunk, 0, chunk.size)
        if (rms < SILENCE_RMS) return
        if (!state.began) {
            state.began = true
            safe { cb.beginningOfSpeech() }
        }
        val text = engine.transcribe(chunk, lang)?.trim()
        if (cancelled || text.isNullOrBlank()) return
        state.segments += text
        if (segmentedSession && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            safe { cb.segmentResults(resultBundle(text)) }
        } else {
            safe { cb.partialResults(resultBundle(state.segments.joinToString(" "))) }
        }
    }

    private fun deliverTerminal(state: StreamState) {
        onComplete()
        if (segmentedSession && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            safe { cb.endOfSegmentedSession() }
            return
        }
        val joined = state.segments.joinToString(" ").trim()
        if (joined.isEmpty()) {
            safe { cb.error(SpeechRecognizer.ERROR_NO_MATCH) }
        } else {
            safe { cb.results(resultBundle(joined)) }
        }
    }

    private fun failWithError(code: Int) {
        onComplete()
        safe { cb.error(code) }
    }

    private fun resultBundle(text: String): Bundle =
        Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
            putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(1f))
        }

    private fun closeDescriptorQuietly() {
        if (!descriptorClosed.compareAndSet(false, true)) return
        try {
            audioSource.descriptor.close()
        } catch (e: IOException) {
            Log.debug(TAG, "AudioSource descriptor close failed", e)
        }
    }

    private companion object {
        const val TAG = "WhisperAudioSource"
        const val READ_BUFFER_BYTES = 8_192
        const val SAMPLE_RATE = PcmStreamConverter.TARGET_SAMPLE_RATE
        const val MIN_SPLIT_SAMPLES = SAMPLE_RATE * 20
        const val MAX_CHUNK_SAMPLES = SAMPLE_RATE * 29
        const val INITIAL_BUFFER_SAMPLES = SAMPLE_RATE * 30

        /** Upper bound (4 hours at 16 kHz) preventing an infinite pipe from pinning the service forever. */
        const val MAX_TOTAL_SAMPLES = SAMPLE_RATE.toLong() * 60L * 60L * 4L

        /** Skip pure digital silence so Whisper does not hallucinate text on empty audio. */
        const val SILENCE_RMS = 8.0
    }
}
