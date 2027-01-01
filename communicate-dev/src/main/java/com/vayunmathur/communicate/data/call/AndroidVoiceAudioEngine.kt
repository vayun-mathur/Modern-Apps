package com.vayunmathur.communicate.data.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.vayunmathur.library.log.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-duplex Android platform voice audio pipeline (`AudioRecord` + OS AEC/NS/AGC +
 * low-latency `AudioTrack`) bridged to a pure-Rust [CommunicateRtcNative] 1:1 or Group SFU session.
 *
 * Automatically dispatches between Android OS [OpusMediaCodec] (`audio/opus`) when Opus is
 * negotiated and pure-Rust G.711 (`PCMU`/`PCMA`) when the remote PBX selects G.711. In SFU group
 * mode ([sfuMode] = true), maintains one [OpusMediaCodec] decoder per active remote `demuxId` and
 * mixes all decoded streams into the single [AudioTrack] output.
 */
class AndroidVoiceAudioEngine(
    private val appContext: Context,
    private val sessionHandle: Long,
    private val sfuMode: Boolean = false,
) {
    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)

    private var previousAudioMode: Int? = null
    private var captureThread: Thread? = null
    private var playoutThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var opusCodec: OpusMediaCodec? = null
    private val sfuPeerCodecs = HashMap<Int, OpusMediaCodec>()
    private val codecLock = Any()

    fun setMuted(isMuted: Boolean) {
        muted.set(isMuted)
    }

    /** Start capture + playout threads if not already running. Safe on host JVM (no-op). */
    @SuppressLint("MissingPermission")
    fun start() {
        if (!WebRtcInit.isAndroidArtRuntime) return
        if (!running.compareAndSet(false, true)) return

        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            previousAudioMode = am.mode
            runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
        }

        val rec = createAudioRecord()
        val track = createAudioTrack()
        if (rec == null || track == null) {
            Log.error(TAG, "AudioRecord/AudioTrack init failed (rec=${rec != null}, track=${track != null})")
            runCatching { rec?.release() }
            runCatching { track?.release() }
            running.set(false)
            restoreAudioMode()
            return
        }

        audioRecord = rec
        audioTrack = track
        attachAudioEffects(rec.audioSessionId)

        captureThread = Thread({ runCaptureLoop(rec) }, "rtc-audio-cap").apply { start() }
        playoutThread = Thread({ runPlayoutLoop(track) }, "rtc-audio-play").apply { start() }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { audioRecord?.stop() }
        runCatching { audioTrack?.stop() }
        runCatching { captureThread?.join(THREAD_JOIN_MS) }
        runCatching { playoutThread?.join(THREAD_JOIN_MS) }
        captureThread = null
        playoutThread = null
        releaseEffects()
        runCatching { audioRecord?.release() }
        runCatching { audioTrack?.release() }
        audioRecord = null
        audioTrack = null
        synchronized(codecLock) {
            opusCodec?.close()
            opusCodec = null
            sfuPeerCodecs.values.forEach { runCatching { it.close() } }
            sfuPeerCodecs.clear()
        }
        restoreAudioMode()
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? = runCatching {
        val minBuf = AudioRecord.getMinBufferSize(
            OpusMediaCodec.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufSize = maxOf(minBuf, OpusMediaCodec.FRAME_BYTES_48K * BUFFER_FRAMES)
        val format = AudioFormat.Builder()
            .setSampleRate(OpusMediaCodec.SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufSize)
            .build()
        if (rec.state == AudioRecord.STATE_INITIALIZED) {
            rec
        } else {
            rec.release()
            null
        }
    }.getOrNull()

    private fun createAudioTrack(): AudioTrack? = runCatching {
        val minBuf = AudioTrack.getMinBufferSize(
            OpusMediaCodec.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufSize = maxOf(minBuf, OpusMediaCodec.FRAME_BYTES_48K * BUFFER_FRAMES)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(OpusMediaCodec.SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (track.state == AudioTrack.STATE_INITIALIZED) {
            track
        } else {
            track.release()
            null
        }
    }.getOrNull()

    private fun attachAudioEffects(audioSessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = runCatching { NoiseSuppressor.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        }
        if (AutomaticGainControl.isAvailable()) {
            agc = runCatching { AutomaticGainControl.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        }
    }

    private fun releaseEffects() {
        runCatching { aec?.release() }
        runCatching { ns?.release() }
        runCatching { agc?.release() }
        aec = null
        ns = null
        agc = null
    }

    private fun ensureOpusCodec(): OpusMediaCodec? = synchronized(codecLock) {
        opusCodec ?: OpusMediaCodec().takeIf { it.start() }?.also { opusCodec = it }
    }

    private fun ensureSfuPeerCodec(demuxId: Int): OpusMediaCodec? = synchronized(codecLock) {
        sfuPeerCodecs[demuxId] ?: OpusMediaCodec().takeIf { it.start() }?.also { sfuPeerCodecs[demuxId] = it }
    }

    private fun runCaptureLoop(rec: AudioRecord) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val pcmBuf = ByteArray(OpusMediaCodec.FRAME_BYTES_48K)
        runCatching { rec.startRecording() }.onFailure { return }
        while (running.get()) {
            val read = rec.read(pcmBuf, 0, pcmBuf.size, AudioRecord.READ_BLOCKING)
            val ready = read == pcmBuf.size && !muted.get() && (sfuMode || CommunicateRtcNative.isConnected(sessionHandle))
            if (ready) {
                sendCapturedFrame(pcmBuf)
            }
        }
    }

    private fun sendCapturedFrame(pcmBuf: ByteArray) {
        if (sfuMode) {
            val opus = ensureOpusCodec()?.encodeFrame(pcmBuf)
            if (opus != null) {
                CommunicateRtcNative.sfuPushAudio(sessionHandle, opus, isPcm16 = false)
            }
            return
        }
        when (CommunicateRtcNative.negotiatedCodec(sessionHandle)) {
            CommunicateRtcNative.CODEC_OPUS -> {
                val opus = ensureOpusCodec()?.encodeFrame(pcmBuf)
                if (opus != null) {
                    CommunicateRtcNative.pushOutgoingAudio(sessionHandle, opus, isPcm48 = false)
                }
            }
            CommunicateRtcNative.CODEC_PCMU,
            CommunicateRtcNative.CODEC_PCMA,
            -> CommunicateRtcNative.pushOutgoingAudio(sessionHandle, pcmBuf, isPcm48 = true)
        }
    }

    private fun runPlayoutLoop(track: AudioTrack) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val silence = ByteArray(OpusMediaCodec.FRAME_BYTES_48K)
        runCatching { track.play() }.onFailure { return }
        while (running.get()) {
            val tagged = if (sfuMode) {
                CommunicateRtcNative.sfuPullMixedAudio(sessionHandle)
            } else {
                CommunicateRtcNative.pullIncomingAudio(sessionHandle)
            }
            val pcmToPlay = decodePulledFrame(tagged) ?: silence
            track.write(pcmToPlay, 0, pcmToPlay.size, AudioTrack.WRITE_BLOCKING)
        }
    }

    private fun decodePulledFrame(tagged: ByteArray?): ByteArray? {
        if (tagged == null || tagged.isEmpty()) return null
        return when (tagged[0].toInt()) {
            CommunicateRtcNative.PULLED_TAG_PCM48 ->
                if (tagged.size > 1) tagged.copyOfRange(1, tagged.size) else null
            CommunicateRtcNative.PULLED_TAG_OPUS ->
                if (tagged.size > 1) {
                    val packet = tagged.copyOfRange(1, tagged.size)
                    ensureOpusCodec()?.decodeFrame(packet)
                } else {
                    null
                }
            CommunicateRtcNative.PULLED_TAG_MISSING_OPUS ->
                ensureOpusCodec()?.concealMissingFrame()
            CommunicateRtcNative.PULLED_TAG_SFU_OPUS_BATCH -> decodeAndMixSfuOpusBatch(tagged)
            else -> null
        }
    }

    private fun decodeAndMixSfuOpusBatch(raw: ByteArray): ByteArray? {
        if (raw.size < 2) return null
        val count = raw[1].toInt() and BYTE_MASK
        if (count == 0) return null
        val bb = ByteBuffer.wrap(raw, 2, raw.size - 2).order(ByteOrder.BIG_ENDIAN)
        val decodedStreams = ArrayList<ByteArray>(count)
        for (ignored in 0 until count) {
            if (bb.remaining() < SFU_BATCH_ENTRY_HEADER_BYTES) break
            val demuxId = bb.int
            val kind = bb.get().toInt() and BYTE_MASK
            val len = bb.short.toInt() and SHORT_MASK
            if (bb.remaining() < len) break
            val payload = ByteArray(len)
            if (len > 0) bb.get(payload)
            val codec = ensureSfuPeerCodec(demuxId) ?: continue
            val pcm = when (kind) {
                CommunicateRtcNative.PULLED_TAG_OPUS -> codec.decodeFrame(payload)
                CommunicateRtcNative.PULLED_TAG_MISSING_OPUS -> codec.concealMissingFrame()
                else -> null
            }
            if (pcm != null && pcm.size >= 2) decodedStreams.add(pcm)
        }
        return mixLePcm16Streams(decodedStreams)
    }

    private fun mixLePcm16Streams(streams: List<ByteArray>): ByteArray? {
        if (streams.isEmpty()) return null
        if (streams.size == 1) return streams[0]
        val maxSamples = streams.maxOf { it.size / 2 }
        if (maxSamples == 0) return null
        val out = ByteArray(maxSamples * 2)
        for (i in 0 until maxSamples) {
            var acc = 0
            val byteIdx = i * 2
            for (stream in streams) {
                if (byteIdx + 1 < stream.size) {
                    val lo = stream[byteIdx].toInt() and BYTE_MASK
                    val hi = stream[byteIdx + 1].toInt()
                    acc += ((hi shl BITS_PER_BYTE) or lo).toShort().toInt()
                }
            }
            val clamped = acc.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[byteIdx] = (clamped and BYTE_MASK).toByte()
            out[byteIdx + 1] = ((clamped ushr BITS_PER_BYTE) and BYTE_MASK).toByte()
        }
        return out
    }

    private fun restoreAudioMode() {
        val prev = previousAudioMode ?: return
        previousAudioMode = null
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        runCatching { am?.mode = prev }
    }

    private companion object {
        private const val TAG = "AndroidVoiceAudioEngine"
        private const val BUFFER_FRAMES = 4
        private const val THREAD_JOIN_MS = 1_000L
        private const val SFU_BATCH_ENTRY_HEADER_BYTES = 7
        private const val BYTE_MASK = 0xFF
        private const val SHORT_MASK = 0xFFFF
        private const val BITS_PER_BYTE = 8
    }
}
