package com.vayunmathur.camera.platform

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Surface
import com.vayunmathur.camera.platform.camera2.AudioEncoderPolicy
import com.vayunmathur.camera.platform.camera2.EncoderSurfaceHandoff
import com.vayunmathur.camera.platform.camera2.MuxerStartPolicy
import com.vayunmathur.camera.platform.camera2.RecordingSessionOwnership
import com.vayunmathur.camera.platform.camera2.SharedRecordingCoreLifecycle
import com.vayunmathur.camera.platform.camera2.toRaw
import com.vayunmathur.library.log.Log
import java.io.File
import java.nio.ByteBuffer

/**
 * Shared codec/muxer/drain core (SloMoEnginePolicy piece 2), extracted from
 * [Camera2VideoRecordingEngine] so the same encoder, muxer and drain can
 * run under an externally-owned session — the constrained high-speed
 * session — instead of only under the engine's own regular session.
 *
 * This core owns no camera device and no capture session. Its caller owns
 * the session, lists [prepareEncoderSurface]'s surface as a configure-time
 * target, and drives the stop boundary (stop repeating first, then
 * [signalVideoEos]). The engine keeps that exact flow for its own regular
 * session; the slo-mo glue drives it from `Camera2HighSpeedSession`.
 *
 * Ordering is enforced twice: [EncoderSurfaceHandoff] for the codec-first
 * surface handoff and [SharedRecordingCoreLifecycle] for drain/EOS/finalize.
 */
class Camera2RecordingCore(
    val config: CustomRecordingConfig,
    private val initialBitrateBps: () -> Int,
    ownership: RecordingSessionOwnership = RecordingSessionOwnership.ENGINE_OWNED,
    /** Live input-device list for [config]'s preferred-device choice (engine-supplied). */
    private val audioInputDevices: () -> List<android.media.AudioDeviceInfo> = { emptyList() },
) {
    val lifecycle = SharedRecordingCoreLifecycle(ownership)
    private val encoderHandoff = EncoderSurfaceHandoff()

    private var preparedEncoderSurface: Surface? = null
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null

    @Volatile private var muxerStarted = false
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1

    /**
     * True when this recording will mux an audio track: audio was
     * requested AND an Opus encoder was created (see
     * [AudioEncoderPolicy]). False means video-only — either audio was
     * not requested, or no Opus encoder exists / the muxer rejected the
     * Opus track. Never true for AAC: there is no AAC path.
     */
    @Volatile private var audioTrackExpected = false

    /** True once MediaMuxer has rejected or AudioRecord failed the Opus track (dropped to video-only). */
    @Volatile private var audioMuxerRejected = false

    /** True when the finished file will carry an Opus audio track. */
    val hasAudioTrack: Boolean get() = audioTrackExpected && !audioMuxerRejected

    // Per-track PTS bases: encoder output timestamps start at the
    // sensor/monotonic clock (a huge base), audio at zero. Both tracks
    // are rebased to their first sample so the muxed container starts
    // at ~0 and reports a true duration.
    private var videoBasePtsUs = -1L
    private var audioBasePtsUs = -1L

    /** Frames written on the slo-mo path (synthesized playback PTS source). */
    private var videoFrameIndex = 0L

    @Volatile private var draining = false

    @Volatile private var videoEosReceived = false

    @Volatile private var audioEosReceived = false
    private var drainThread: Thread? = null
    private var audioThread: Thread? = null

    val isMuxerStarted: Boolean get() = muxerStarted

    /**
     * Configures the video codec and exposes its input surface before any
     * camera session is opened. Idempotent; returns null on failure.
     */
    fun prepareEncoderSurface(): Surface? {
        preparedEncoderSurface?.let { return it }
        return try {
            val codec = videoCodec ?: configureVideoCodec()
            val surface = codec.createInputSurface()
            encoderHandoff.markSurfaceExposed()
            lifecycle.markSurfacePrepared()
            preparedEncoderSurface = surface
            surface
        } catch (e: IllegalStateException) {
            Log.error("Camera2Recorder", "prepareEncoderSurface failed", e)
            null
        }
    }

    fun preparedEncoderSurface(): Surface? = preparedEncoderSurface

    private fun configureVideoCodec(): MediaCodec {
        val videoFormat =
            MediaFormat
                .createVideoFormat(config.videoMime, config.width, config.height)
                .apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, initialBitrateBps())
                    // The encoder is told the rate frames actually arrive
                    // (capture rate for slo-mo): at the playback rate it
                    // frame-drops the high-speed stream down to a fraction
                    // of the captured frames (device-proven). Playback
                    // timing is carried by the muxed PTS, not this field.
                    setInteger(MediaFormat.KEY_FRAME_RATE, maxOf(config.fps, config.captureFps))
                    if (config.captureFps != config.fps) {
                        setInteger(MediaFormat.KEY_CAPTURE_RATE, config.captureFps)
                    }
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.iFrameIntervalSec)
                }
        val configured =
            MediaCodec.createEncoderByType(config.videoMime).apply {
                configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        videoCodec = configured
        encoderHandoff.markCodecConfigured()
        return configured
    }

    /**
     * Creates the muxer and (when enabled) the Opus audio codec. Video
     * codec must already be configured.
     *
     * Opus is the only audio encoding (see [AudioEncoderPolicy]): when
     * no Opus encoder exists, or creating/configuring it fails, no audio
     * codec is created at all and the recording proceeds video-only with
     * a logged reason — never an AAC fallback.
     */
    fun setupMuxerAndAudio(
        outputFile: File,
        orientationDegrees: Int = config.orientationDegrees,
    ) {
        if (videoCodec == null) configureVideoCodec()
        audioTrackExpected = false
        audioMuxerRejected = false
        if (config.audioEnabled) {
            val mime =
                AudioEncoderPolicy.resolveAudioMime(
                    opusEncoderAvailable = CodecSupport.isOpusAudioEncoderAvailable,
                )
            if (mime == null) {
                Log.error(
                    "Camera2Recorder",
                    "No Opus audio encoder on this device; recording video-only (AAC is not an option)",
                )
            } else {
                try {
                    val audioFormat =
                        MediaFormat
                            .createAudioFormat(
                                mime,
                                config.audioSampleRate,
                                1,
                            ).apply {
                                setInteger(MediaFormat.KEY_BIT_RATE, config.audioBitrateBps)
                                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AUDIO_MAX_INPUT_BYTES)
                            }
                    audioCodec =
                        MediaCodec.createEncoderByType(mime).apply {
                            configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                            start()
                        }
                    audioTrackExpected = true
                } catch (e: Exception) {
                    // Opus encoder unusable on this device: record
                    // video-only rather than fall back to AAC.
                    Log.error(
                        "Camera2Recorder",
                        "Opus audio encoder unavailable; recording video-only",
                        e,
                    )
                    try {
                        audioCodec?.release()
                    } catch (releaseErr: IllegalStateException) {
                        Log.dev("Camera2Recorder", "audioCodec.release failed after init error", releaseErr)
                    }
                    audioCodec = null
                }
            }
        }
        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        // Encoder frames stay sensor-oriented; the hint is the only
        // rotation a dumb player will ever apply, so it must be set
        // before the muxer starts (and before any track is added).
        muxer?.setOrientationHint(
            com.vayunmathur.camera.domain.CaptureRotation
                .normalize(orientationDegrees),
        )
    }

    fun startVideoCodec() {
        videoCodec?.start()
    }

    fun markSessionStreaming() {
        encoderHandoff.markSessionStreaming()
    }

    fun startDrain() {
        draining = true
        videoEosReceived = false
        audioEosReceived = false
        lifecycle.markDraining()
        drainThread =
            Thread({
                val bufferInfo = MediaCodec.BufferInfo()
                var flushDeadlineMs = -1L
                while (true) {
                    val hasAudio = audioCodec != null && !audioEosReceived && hasAudioTrack
                    val timeoutUs = if (hasAudio) DRAIN_DUAL_TIMEOUT_US else DRAIN_SINGLE_TIMEOUT_US
                    if (!videoEosReceived) drainCodec(videoCodec, isVideo = true, bufferInfo, timeoutUs)
                    if (!audioEosReceived) {
                        drainCodec(audioCodec, isVideo = false, bufferInfo, if (videoEosReceived) timeoutUs else 0L)
                    }
                    if (!draining) {
                        val audioDone = audioEosReceived || audioCodec == null || !hasAudioTrack
                        if (videoEosReceived && audioDone) break
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (flushDeadlineMs < 0L) flushDeadlineMs = now + DRAIN_FLUSH_DEADLINE_MS
                        if (now >= flushDeadlineMs) break
                    }
                }
            }, "Camera2RecorderDrain").apply { start() }
    }

    private fun drainCodec(
        codec: MediaCodec?,
        isVideo: Boolean,
        info: MediaCodec.BufferInfo,
        initialTimeoutUs: Long,
    ) {
        codec ?: return
        var timeoutUs = initialTimeoutUs
        while (true) {
            val index =
                try {
                    codec.dequeueOutputBuffer(info, timeoutUs)
                } catch (_: IllegalStateException) {
                    if (isVideo) videoEosReceived = true else audioEosReceived = true
                    return
                }
            timeoutUs = 0L
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = codec.outputFormat
                    val m = muxer ?: return
                    if (isVideo) {
                        if (videoTrackIndex < 0 && !muxerStarted) {
                            videoTrackIndex = m.addTrack(format)
                        }
                    } else if (!audioMuxerRejected && audioTrackIndex < 0 && !muxerStarted) {
                        try {
                            audioTrackIndex = m.addTrack(format)
                        } catch (e: RuntimeException) {
                            // MediaMuxer cannot mux Opus into MP4 on
                            // this device/API level: drop the audio
                            // track and keep the video (never AAC).
                            Log.error(
                                "Camera2Recorder",
                                "MediaMuxer rejected the Opus track; recording video-only",
                                e,
                            )
                            audioMuxerRejected = true
                            audioTrackExpected = false
                        }
                    }
                    tryStartMuxer(m)
                }
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    muxer?.let { tryStartMuxer(it) }
                    return
                }
                index >= 0 -> {
                    val isCodecConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val trackIndex = if (isVideo) videoTrackIndex else audioTrackIndex
                    if (muxerStarted && !isCodecConfig && info.size > 0 && trackIndex >= 0) {
                        val buffer: ByteBuffer? = codec.getOutputBuffer(index)
                        if (buffer != null) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val base =
                                if (isVideo) {
                                    if (videoBasePtsUs < 0) videoBasePtsUs = info.presentationTimeUs
                                    videoBasePtsUs
                                } else {
                                    if (audioBasePtsUs < 0) audioBasePtsUs = info.presentationTimeUs
                                    audioBasePtsUs
                                }
                            val adjusted =
                                MediaCodec.BufferInfo().apply {
                                    set(
                                        info.offset,
                                        info.size,
                                        when {
                                            isVideo && config.captureFps > config.fps ->
                                                com.vayunmathur.camera.platform.camera2.SloMoTimestampStretch
                                                    .playbackPtsUs(videoFrameIndex++, config.fps)
                                            else -> maxOf(0L, info.presentationTimeUs - base)
                                        },
                                        info.flags,
                                    )
                                }
                            muxer?.writeSampleData(trackIndex, buffer, adjusted)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        if (isVideo) videoEosReceived = true else audioEosReceived = true
                        return
                    }
                }
                else -> return
            }
        }
    }

    private fun tryStartMuxer(m: MediaMuxer) {
        if (
            !muxerStarted &&
            MuxerStartPolicy.shouldStart(
                hasVideoTrack = videoTrackIndex >= 0,
                hasAudioTrack = audioTrackIndex >= 0,
                audioEnabled = audioTrackExpected,
            )
        ) {
            m.start()
            muxerStarted = true
        }
    }

    private fun dropAudioTrack(
        reason: String,
        cause: Throwable? = null,
    ) {
        if (cause != null) {
            Log.error("Camera2Recorder", reason, cause)
        } else {
            Log.error("Camera2Recorder", reason)
        }
        audioMuxerRejected = true
        audioTrackExpected = false
        audioEosReceived = true
        releaseMediaResource("audioRecord.release") { audioRecord?.release() }
        audioRecord = null
    }

    /** AudioRecord (mono) -> Opus encoder input buffers, with codec timestamps. No-op without audio. */
    fun startAudio() {
        // No Opus encoder (or audio not requested): nothing to feed.
        if (!config.audioEnabled || !audioTrackExpected) return
        val minBuffer =
            AudioRecord.getMinBufferSize(
                config.audioSampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        if (minBuffer <= 0) {
            dropAudioTrack("AudioRecord min buffer unavailable: $minBuffer; recording video-only")
            return
        }
        @SuppressLint("MissingPermission")
        val record =
            try {
                AudioRecord(
                    MediaRecorder.AudioSource.CAMCORDER,
                    config.audioSampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer, AUDIO_MAX_INPUT_BYTES),
                )
            } catch (e: RuntimeException) {
                dropAudioTrack("AudioRecord init failed; recording video-only", e)
                return
            }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            try {
                record.release()
            } catch (e: IllegalStateException) {
                Log.dev("Camera2Recorder", "uninitialized AudioRecord.release failed", e)
            }
            dropAudioTrack("AudioRecord uninitialized; recording video-only")
            return
        }
        audioRecord = record
        // Prefer the chosen physical mic (no explicit choice clears any
        // preference so the system routes). A disconnected/rejected device never fails the
        // recording: the seam swallows it and recording continues on the
        // system-routed input. If the device disconnects mid-recording,
        // Android reroutes the live AudioRecord itself; the read loop
        // below just keeps running.
        val applied =
            com.vayunmathur.camera.platform.camera2.PreferredAudioDeviceApplication.apply(
                selection = config.audioInputDevice,
                devices = runCatching { audioInputDevices() }.getOrDefault(emptyList()),
                idOf = { it.id },
                typeOf = { it.type },
                setPreferred = { device -> record.setPreferredDevice(device) },
                nameOf = { it.productName?.toString() },
                addressOf = { it.address },
            )
        if (!applied.selection.isAuto && !applied.applied) {
            Log.status(
                "Camera2Recorder",
                "Preferred audio input unavailable; recording on the system-routed input",
            )
        }
        try {
            record.startRecording()
        } catch (e: IllegalStateException) {
            dropAudioTrack("AudioRecord.startRecording failed; recording video-only", e)
            return
        } catch (e: SecurityException) {
            dropAudioTrack("AudioRecord.startRecording denied; recording video-only", e)
            return
        }
        // Honest readback: the setter accepting a device does not prove the
        // route followed it, so compare the now-routed input against the
        // physical device that was picked (dev breadcrumb + a status line
        // when an explicit pick did not stick; recording continues either way).
        val routed = runCatching { record.routedDevice }.getOrNull()
        Log.dev(
            "Camera2Recorder",
            "audio route: wanted=${applied.selection} applied=${applied.applied} " +
                "routed=${routed?.let { "id=${it.id} type=${it.type} name=${it.productName} address=${it.address}" }}",
        )
        if (!applied.selection.isAuto && routed != null) {
            val stuck =
                com.vayunmathur.camera.platform.camera2.AudioInputDevicePolicy.isRoutedTo(
                    applied.selection,
                    runCatching { audioInputDevices() }
                        .getOrDefault(emptyList())
                        .map { it.toRaw() },
                    routed.toRaw(),
                )
            if (!stuck) {
                Log.status(
                    "Camera2Recorder",
                    "Preferred audio input did not route; recording on the system-routed input",
                )
            }
        }
        audioThread =
            Thread({
                val chunk = ByteArray(AUDIO_CHUNK_BYTES)
                var presentationUs = 0L
                val codec = audioCodec ?: return@Thread
                while (draining) {
                    val read = record.read(chunk, 0, chunk.size)
                    if (read <= 0) continue
                    val inputIndex =
                        try {
                            codec.dequeueInputBuffer(AUDIO_DEQUEUE_TIMEOUT_US)
                        } catch (_: IllegalStateException) {
                            break
                        }
                    if (inputIndex < 0) continue
                    val input = codec.getInputBuffer(inputIndex)
                    if (input == null) {
                        try {
                            codec.queueInputBuffer(inputIndex, 0, 0, presentationUs, 0)
                        } catch (
                            _: IllegalStateException,
                        ) {
                            break
                        }
                        continue
                    }
                    input.clear()
                    val toCopy = minOf(read, input.remaining())
                    input.put(chunk, 0, toCopy)
                    try {
                        codec.queueInputBuffer(inputIndex, 0, toCopy, presentationUs, 0)
                    } catch (_: IllegalStateException) {
                        break
                    }
                    presentationUs += toCopy.toLong() * 1_000_000L / (config.audioSampleRate * AUDIO_BYTES_PER_SAMPLE)
                }
                // Queue explicit EOS so drainCodec finishes flushing Opus packets cleanly.
                try {
                    val eosIndex = codec.dequeueInputBuffer(AUDIO_DEQUEUE_TIMEOUT_US)
                    if (eosIndex >= 0) {
                        codec.queueInputBuffer(eosIndex, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                } catch (e: IllegalStateException) {
                    Log.dev("Camera2Recorder", "Audio EOS queue skipped after codec stop", e)
                }
            }, "Camera2RecorderAudio").apply { start() }
    }

    fun signalVideoEos() {
        try {
            videoCodec?.signalEndOfInputStream()
            encoderHandoff.markEosSignalled()
            lifecycle.markEosSignalled()
        } catch (e: IllegalStateException) {
            Log.status("Camera2Recorder", "signalEndOfInputStream failed", e)
        }
        draining = false
    }

    fun stopAudio() {
        try {
            audioRecord?.stop()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "audioRecord.stop failed", e)
        }
    }

    fun joinDrainAndAudio(timeoutMs: Long = DRAIN_JOIN_TIMEOUT_MS) {
        drainThread?.join(timeoutMs)
        audioThread?.join(timeoutMs)
    }

    fun finishMuxer() {
        if (muxerStarted) {
            try {
                muxer?.stop()
            } catch (e: IllegalStateException) {
                Log.status("Camera2Recorder", "muxer.stop failed during finalize", e)
            }
        }
        lifecycle.markFinalized()
    }

    fun setVideoBitrate(bitrateBps: Int) {
        videoCodec?.setParameters(
            Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps)
            },
        )
    }

    fun release() {
        draining = false
        try {
            audioRecord?.stop()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "audioRecord.stop failed on release", e)
        }
        val current = Thread.currentThread()
        if (drainThread != null && drainThread !== current) {
            try {
                drainThread?.join(DRAIN_JOIN_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.dev("Camera2Recorder", "drainThread.join interrupted on release", e)
            }
        }
        if (audioThread != null && audioThread !== current) {
            try {
                audioThread?.join(DRAIN_JOIN_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.dev("Camera2Recorder", "audioThread.join interrupted on release", e)
            }
        }
        releaseMediaResource("audioRecord") { audioRecord?.release() }
        releaseMediaResource("audioCodec.stop") { audioCodec?.stop() }
        releaseMediaResource("audioCodec.release") { audioCodec?.release() }
        releaseMediaResource("videoCodec.stop") { videoCodec?.stop() }
        releaseMediaResource("videoCodec.release") { videoCodec?.release() }
        releaseMediaResource("muxer.release") { muxer?.release() }
        releaseMediaResource("preparedEncoderSurface.release") { preparedEncoderSurface?.release() }
        preparedEncoderSurface = null
        encoderHandoff.markReleased()
        lifecycle.markReleased()
        audioRecord = null
        audioCodec = null
        videoCodec = null
        muxer = null
        muxerStarted = false
        videoTrackIndex = -1
        audioTrackIndex = -1
        audioTrackExpected = false
        audioMuxerRejected = false
        videoEosReceived = false
        audioEosReceived = false
        videoBasePtsUs = -1L
        audioBasePtsUs = -1L
        videoFrameIndex = 0L
        drainThread = null
        audioThread = null
    }

    private inline fun releaseMediaResource(
        name: String,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "$name failed on release", e)
        }
    }

    companion object {
        private const val AUDIO_MAX_INPUT_BYTES = 16_384
        private const val AUDIO_CHUNK_BYTES = 4_096
        private const val AUDIO_BYTES_PER_SAMPLE = 2
        private const val AUDIO_DEQUEUE_TIMEOUT_US = 10_000L
        private const val DRAIN_SINGLE_TIMEOUT_US = 10_000L
        private const val DRAIN_DUAL_TIMEOUT_US = 4_000L
        private const val DRAIN_FLUSH_DEADLINE_MS = 1_500L
        const val DRAIN_JOIN_TIMEOUT_MS = 2_000L
    }
}
