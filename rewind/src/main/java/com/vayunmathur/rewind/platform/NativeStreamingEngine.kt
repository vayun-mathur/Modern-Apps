package com.vayunmathur.rewind.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.SpeakerEmbedderHandle
import com.vayunmathur.library.ml.StreamingAsrHandle
import com.vayunmathur.library.ml.VadHandle
import com.vayunmathur.rewind.domain.EnergyVad
import com.vayunmathur.rewind.domain.UtteranceSplitter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Native streaming Zipformer engine for Rewind: captures 16 kHz mono PCM from [AudioRecord],
 * gates speech frames through [VadHandle] (or [EnergyVad] fallback when native VAD is absent),
 * streams speech and hangover frames into [StreamingAsrHandle.acceptChunk], and flushes utterances
 * on [UtteranceSplitter] pauses via [StreamingAsrHandle.finishUtterance].
 *
 * When [SpeakerEmbedderHandle] is available, buffers the active utterance's speech PCM in RAM (up
 * to [SpeakerEmbedderHandle.MAX_SAMPLES], never persisted), computes one 192-dim speaker embedding
 * at utterance end, and passes it to [onUtterance] so [com.vayunmathur.rewind.service.CaptureService]
 * feeds [com.vayunmathur.rewind.domain.OnlineSpeakerClusterer]; when absent/unavailable or too
 * short, emits `null` so diarization falls back to the turn-based heuristic.
 */
class NativeStreamingEngine(
    private val context: Context,
    private val asr: StreamingAsrHandle,
    private val vad: VadHandle? = null,
    private val speaker: SpeakerEmbedderHandle? = null,
    private val energyVad: EnergyVad = EnergyVad(),
    private val pauseMs: Long = DEFAULT_PAUSE_MS,
) : TranscriptionEngine {
    private val running = AtomicBoolean(false)
    private val utteranceStartedAt = AtomicLong(0L)
    private val pendingEmbedding = AtomicReference<FloatArray?>(null)

    @Volatile
    private var record: AudioRecord? = null

    @Volatile
    private var thread: Thread? = null

    override fun start(
        onUtterance: (Long, String, FloatArray?) -> Unit,
        onError: (String) -> Unit,
        onPartial: (String) -> Unit,
    ) {
        if (!asr.isAvailable) {
            onError("unavailable")
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError("missing_record_audio_permission")
            return
        }
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuf <= 0) {
            onError("audio_unavailable")
            return
        }
        // Broad catch is deliberate: AudioRecord's constructor throws undocumented RuntimeExceptions
        // on bad audio HAL state.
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
            onError("audio_init_failed")
            return
        }

        asr.listener =
            object : StreamingAsrHandle.Listener {
                override fun onPartial(text: String) {
                    if (text.isNotBlank()) onPartial(text)
                }

                override fun onFinal(text: String) {
                    val trimmed = text.trim()
                    val started = utteranceStartedAt.getAndSet(0L)
                    val embedding = pendingEmbedding.getAndSet(null)
                    if (trimmed.isNotEmpty()) {
                        val at = if (started > 0L) started else System.currentTimeMillis()
                        onUtterance(at, trimmed, embedding)
                    }
                }
            }

        record = rec
        running.set(true)
        try {
            rec.startRecording()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "startRecording failed", e)
            cleanupAfterStartFailure(rec)
            onError("audio_start_failed")
            return
        } catch (e: SecurityException) {
            Log.error(TAG, "startRecording failed", e)
            cleanupAfterStartFailure(rec)
            onError("missing_record_audio_permission")
            return
        }

        thread =
            Thread({ captureLoop(rec, onError) }, "rewind-native-asr").apply {
                isDaemon = true
                start()
            }
    }

    private fun cleanupAfterStartFailure(rec: AudioRecord) {
        running.set(false)
        record = null
        asr.listener = null
        pendingEmbedding.set(null)
        runCatching { rec.release() }
    }

    private fun captureLoop(
        rec: AudioRecord,
        onError: (String) -> Unit,
    ) {
        val gate = StreamingFrameGate(pauseMs = pauseMs)
        val activeVad = vad?.takeIf { it.isAvailable }
        val activeSpeaker = speaker?.takeIf { it.isAvailable }
        val speechBuffer = activeSpeaker?.let { SpeechAudioBuffer(SpeakerEmbedderHandle.MAX_SAMPLES) }
        activeVad?.reset()
        val shortBuf = ShortArray(FRAME_SAMPLES)
        val floatBuf = FloatArray(FRAME_SAMPLES)
        var consecutiveErrors = 0
        val flushUtterance = {
            val emb =
                if (activeSpeaker != null && speechBuffer != null) {
                    val pcm = speechBuffer.snapshotAndClear()
                    if (pcm.size >= SpeakerEmbedderHandle.MIN_SAMPLES) activeSpeaker.embed(pcm) else null
                } else {
                    null
                }
            pendingEmbedding.set(emb)
            asr.finishUtterance()
            pendingEmbedding.set(null)
        }
        try {
            while (running.get()) {
                val read = rec.read(shortBuf, 0, shortBuf.size)
                if (read <= 0) {
                    if (!running.get()) break
                    consecutiveErrors++
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || consecutiveErrors >= MAX_READ_ERRORS) {
                        Log.error(TAG, "AudioRecord read failed: $read")
                        running.set(false)
                        onError("audio_read_failed")
                        break
                    }
                    continue
                }
                consecutiveErrors = 0
                val frame =
                    if (read == floatBuf.size) {
                        for (i in 0 until read) floatBuf[i] = shortBuf[i] / PCM16_SCALE
                        floatBuf
                    } else {
                        FloatArray(read) { i -> shortBuf[i] / PCM16_SCALE }
                    }
                val isSpeech = classifyFrame(frame, activeVad, energyVad)
                val frameMs = (read * 1000L) / SAMPLE_RATE
                gate.accept(
                    frame = frame,
                    isSpeech = isSpeech,
                    frameMs = frameMs,
                    nowMs = System.currentTimeMillis(),
                    onSpeechStart = { at -> utteranceStartedAt.compareAndSet(0L, at) },
                    onAsrFrame = { pcm -> asr.acceptChunk(pcm) },
                    onUtteranceEnd = flushUtterance,
                    onSpeechFrame = { pcm -> speechBuffer?.append(pcm) },
                )
            }
            if (gate.inSpeech) {
                flushUtterance()
            } else {
                speechBuffer?.clear()
            }
        } finally {
            speechBuffer?.clear()
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }

    override fun stop() {
        running.set(false)
        val activeRec = record
        record = null
        runCatching { activeRec?.stop() }
        val activeThread = thread
        thread = null
        if (activeThread != null && activeThread !== Thread.currentThread()) {
            runCatching { activeThread.join(STOP_JOIN_MS) }
        }
        asr.listener = null
        pendingEmbedding.set(null)
        asr.close()
        vad?.close()
        speaker?.close()
    }

    companion object {
        private const val TAG = "NativeStreamingEngine"
        private const val SAMPLE_RATE = StreamingAsrHandle.SAMPLE_RATE
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val FRAME_SAMPLES = VadHandle.WINDOW_SAMPLES
        private const val PCM16_SCALE = 32768f
        private const val DEFAULT_PAUSE_MS = 500L
        private const val STOP_JOIN_MS = 1_500L
        private const val MAX_READ_ERRORS = 10

        /**
         * Prefer native [VadHandle] whenever it is available and accepts [frame]; fall back to
         * [EnergyVad] only when native VAD is absent, unavailable, or declines a partial read.
         */
        internal fun classifyFrame(
            frame: FloatArray,
            vad: VadHandle?,
            energyVad: EnergyVad,
        ): Boolean =
            classifyFrame(
                frame = frame,
                nativeSpeech = vad?.takeIf { it.isAvailable }?.probability(frame)?.let { it >= vad.threshold },
                energyVad = energyVad,
            )

        internal fun classifyFrame(
            frame: FloatArray,
            nativeSpeech: Boolean?,
            energyVad: EnergyVad,
        ): Boolean = nativeSpeech ?: energyVad.isSpeech(frame)
    }
}

/**
 * Bounded in-memory speech PCM accumulator for per-utterance speaker embedding. Never persisted;
 * cleared immediately after each utterance snapshot.
 */
internal class SpeechAudioBuffer(private val maxSamples: Int) {
    private var buf = FloatArray(minOf(INITIAL_CAPACITY, maxSamples))
    private var size = 0

    val length: Int get() = size

    fun append(frame: FloatArray) {
        val remaining = maxSamples - size
        if (remaining <= 0 || frame.isEmpty()) return
        val copy = minOf(frame.size, remaining)
        val needed = size + copy
        if (needed > buf.size) {
            val grown = minOf(maxSamples, maxOf(needed, buf.size * 2))
            buf = buf.copyOf(grown)
        }
        frame.copyInto(buf, destinationOffset = size, startIndex = 0, endIndex = copy)
        size = needed
    }

    fun snapshotAndClear(): FloatArray {
        val out = buf.copyOf(size)
        size = 0
        return out
    }

    fun clear() {
        size = 0
    }

    companion object {
        private const val INITIAL_CAPACITY = 16_000
    }
}

/**
 * Pure frame-gating state machine for [NativeStreamingEngine]: buffers [preRollFrames] frames of
 * recent audio so speech onset is not clipped, forwards speech and hangover frames to ASR, forwards
 * pre-roll and speech frames (excluding trailing hangover silence) to [onSpeechFrame], and flushes
 * the utterance when [UtteranceSplitter] observes [pauseMs] of silence.
 */
internal class StreamingFrameGate(
    pauseMs: Long = 500L,
    private val preRollFrames: Int = 3,
) {
    private val splitter = UtteranceSplitter(pauseMs = pauseMs)
    private val preRoll = ArrayDeque<FloatArray>(preRollFrames)

    var inSpeech: Boolean = false
        private set

    @Suppress("LongParameterList")
    fun accept(
        frame: FloatArray,
        isSpeech: Boolean,
        frameMs: Long,
        nowMs: Long,
        onSpeechStart: (Long) -> Unit,
        onAsrFrame: (FloatArray) -> Unit,
        onUtteranceEnd: () -> Unit,
        onSpeechFrame: (FloatArray) -> Unit = {},
    ) {
        if (isSpeech) {
            if (!inSpeech) {
                inSpeech = true
                onSpeechStart(nowMs)
                while (preRoll.isNotEmpty()) {
                    val queued = preRoll.removeFirst()
                    onAsrFrame(queued)
                    onSpeechFrame(queued)
                }
            }
            onAsrFrame(frame)
            onSpeechFrame(frame)
            splitter.accept(isSpeech = true, frameMs = frameMs)
            return
        }

        if (!inSpeech) {
            if (preRollFrames > 0) {
                if (preRoll.size == preRollFrames) preRoll.removeFirst()
                preRoll.addLast(frame.copyOf())
            }
            return
        }

        onAsrFrame(frame)
        if (splitter.accept(isSpeech = false, frameMs = frameMs)) {
            inSpeech = false
            onUtteranceEnd()
        }
    }
}
