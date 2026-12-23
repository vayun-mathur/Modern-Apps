package com.vayunmathur.auto.platform

import android.content.Context
import android.media.MediaCodec
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Surface
import com.vayunmathur.auto.BuildConfig
import com.vayunmathur.auto.protocol.AudioCodec
import com.vayunmathur.auto.protocol.DisplayRouteKind
import com.vayunmathur.auto.protocol.DisplayRoutePolicy
import com.vayunmathur.auto.protocol.GalConnection
import com.vayunmathur.auto.protocol.GalMessage
import com.vayunmathur.auto.protocol.VideoCodec
import com.vayunmathur.auto.protocol.gal.MediaAck
import com.vayunmathur.auto.protocol.gal.MediaSetupRequest
import com.vayunmathur.auto.protocol.gal.MediaSetupResponse
import com.vayunmathur.auto.protocol.gal.MediaStartRequest
import com.vayunmathur.auto.protocol.gal.Service
import com.vayunmathur.auto.protocol.gal.VideoConfiguration
import com.vayunmathur.auto.protocol.gal.VideoFocusIndication
import com.vayunmathur.auto.protocol.gal.VideoFocusMode
import com.vayunmathur.auto.protocol.gal.VideoFocusRequest
import com.vayunmathur.auto.protocol.gal.VideoResolution
import com.vayunmathur.library.log.Log
import java.nio.ByteBuffer

/**
 * The video sink channel: brings the display and encoder up once the head unit agrees.
 *
 * The bring-up is a four-step conversation and the order matters — a head unit that gets
 * frames before it has acknowledged the start request drops them silently:
 *
 *  1. → `MediaSetupRequest`      claim the channel for video
 *  2. ← `MediaSetupResponse`     the head unit says which configuration it will accept
 *  3. → `VideoFocusRequest`      ask for the screen
 *  4. → `MediaStartRequest`      then, and only then, start streaming
 */
class VideoSinkChannel(
    private val context: Context,
    private val service: Service,
    private val connection: GalConnection,
    /**
     * Fire-and-forget observations for the phone status screen. Never blocks and never
     * gates streaming: the service forwards these to the session state without waiting.
     */
    private val onEvent: (VideoEvent) -> Unit = {},
) {
    @Volatile
    private var display: CarDisplay? = null

    /** Channel id doubles as the GAL service id. */
    val channelId: Int get() = service.id

    /** Posts teardown and vsync control onto the main thread. */
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * The vsync source. Main thread only: armed in [startVsyncDrain], removed in
     * [release]. Null before streaming and after teardown.
     */
    private var choreographer: Choreographer? = null

    /**
     * Written on the pump thread in [startStreaming], drained and torn down on the
     * main thread by the vsync chain and [release]. Volatile for visibility; the
     * lifecycle is ordered (start posts before any drain, teardown removes callbacks
     * first), so no lock is needed and the pump thread never touches the codec.
     */
    @Volatile
    private var encoder: VideoEncoder? = null
    private var sessionId = -1
    private var configurationIndex = 0
    private var firstFrameSent = false

    /**
     * Whether START went out this session. Gates the STOP in [release]: a
     * channel that never started (setup refused, teardown before START) must
     * not send STOP for a stream the head unit never opened. Written on the
     * pump thread in [startStreaming], read on whatever thread calls
     * [release]; volatile for visibility, no lock needed for one flag.
     */
    @Volatile
    private var streamStarted = false

    @Volatile
    private var released = false

    /** Actual live CarDisplay pixel dimensions; null before streaming or after release. */
    @Volatile
    private var activeDisplaySize: Pair<Int, Int>? = null

    /** Display delegation: feeds, actions and pushes; the channel keeps the wire protocol. */
    internal val wiring = VideoSinkWiring(current = { display })

    /**
     * Frames emitted since the last vsync drain. `drain()` invokes [sendFrame]
     * synchronously, so snapshotting after it returns counts exactly this drain's
     * yield — which is what tells "encoder idle" from "flowing". Main thread only.
     */
    private var framesOutSinceDrain = 0

    /**
     * Chosen from what the head unit advertised in discovery. Starts at entry 0
     * and is re-indexed by the head unit's answer in [onSetupResponse]: the
     * accepted `configurationIndicesList` entry selects into `videoConfigsList`,
     * and the head unit may pick any index -- entry 0 is only the pre-answer
     * placeholder. Written on the pump thread, read on the input thread.
     */
    @Volatile
    private var configuration: VideoConfiguration? =
        service.mediaSink.videoConfigsList.firstOrNull()

    /**
     * Current car-display size in pixels, or null before streaming starts.
     * The input sink scales head-unit touch pixels into this space.
     */
    fun displaySize(): Pair<Int, Int>? {
        if (display == null) return null
        return activeDisplaySize ?: configuration?.codecResolution?.dimensions()
    }

    /**
     * Injects one scaled head-unit touch frame into the car UI, if the render
     * pair is up. The ch8 owner scales first; this only forwards. False means
     * "no display yet", and the frame is dropped rather than queued.
     *
     * Single-pointer DOWN on the now-playing card is consumed as a media
     * toggle; everything else dispatches into the view tree (app tiles,
     * scroll) like before.
     */
    fun injectTouch(touch: ScaledTouch): Boolean =
        display?.input?.injectTouch(
            touch.action,
            touch.pointers.map { Triple(it.x.toFloat(), it.y.toFloat(), it.pointerId) },
            touch.actionIndex,
        ) ?: false

    /** Injects one head-unit key press or release; false with no display up. */
    fun injectKey(
        keycode: Int,
        down: Boolean,
    ): Boolean = display?.input?.injectKey(keycode, down) ?: false

    /** Injects one head-unit scroll tick; false with no display up. */
    fun injectScroll(delta: Int): Boolean = display?.input?.injectScroll(delta) ?: false

    /** Step 1. Called once the channel is open. */
    fun requestSetup() {
        connection.send(
            channelId,
            GalMessage.Media.SETUP_REQUEST,
            MediaSetupRequest
                .newBuilder()
                .setMediaType(MEDIA_TYPE_VIDEO)
                .build()
                .toByteArray(),
        )
    }

    /**
     * Handles an inbound message for this channel.
     *
     * [channelId] scopes the parse: 0x8004 is aliased across services (MediaAck
     * on media channels, SensorError on the sensor channel), so a message for a
     * different channel is ignored rather than misparsed. The service routes
     * every service-channel message here today; a future sensor owner will take
     * its own channel's traffic.
     */
    fun onMessage(
        channelId: Int,
        type: Int,
        payload: ByteArray,
    ) {
        if (channelId != this.channelId) {
            Log.status(TAG, "ignoring 0x${type.toString(HEX_RADIX)} for channel $channelId")
            return
        }
        when (type) {
            GalMessage.Media.CONFIG -> onSetupResponse(payload)
            GalMessage.Video.FOCUS_INDICATION -> onFocus(payload)
            GalMessage.Media.ACK -> onAck(payload)
            // The head unit's answer to our 0x800A UI-config update: no payload
            // semantics were recovered (see VideoCodec), so it is observed like
            // the 0x800B sync pulse -- never answered, never fatal.
            GalMessage.Video.UPDATE_UI_CONFIG_REQUEST ->
                Log.dev(TAG, "update-ui-config response (${payload.size}B); observed")
            else -> Log.dev(TAG, "unhandled video message 0x${type.toString(HEX_RADIX)}")
        }
    }

    private fun onSetupResponse(payload: ByteArray) {
        val response =
            runCatching { MediaSetupResponse.parseFrom(payload) }.getOrElse {
                Log.status(TAG, "malformed video setup response; ignoring", it)
                return
            }
        configurationIndex = response.configurationIndicesList.firstOrNull() ?: 0
        // The answer selects INTO the offered list: re-index so geometry and
        // rate come from the entry the head unit actually accepted, not entry 0.
        // Out-of-range answers keep the discovery placeholder (entry 0).
        val offered = service.mediaSink.videoConfigsList
        logOfferedConfigs(offered, configurationIndex)
        val accepted = offered.getOrNull(configurationIndex)
        if (accepted != null) {
            configuration = accepted
        } else {
            Log.status(
                TAG,
                "head unit accepted video config index $configurationIndex " +
                    "of ${offered.size}; keeping entry 0",
            )
        }
        Log.status(TAG, "head unit accepted video, config index $configurationIndex")

        // Step 3: ask for the screen before starting the stream.
        connection.send(
            channelId,
            GalMessage.Video.FOCUS_REQUEST,
            VideoFocusRequest
                .newBuilder()
                .setMode(VideoFocusMode.VIDEO_FOCUS_PROJECTED)
                .build()
                .toByteArray(),
        )
        startStreaming()
    }

    private fun onFocus(payload: ByteArray) {
        val indication =
            runCatching { VideoFocusIndication.parseFrom(payload) }.getOrElse {
                Log.status(TAG, "malformed video focus indication; ignoring", it)
                return
            }
        // The session owns arbitration: it folds the mode -- or ignores an absent
        // one, since the lite runtime drops unknown enum values on parse -- and
        // notifies the service, which mirrors it to the phone UI and the
        // input/audio gates.
        connection.session.onVideoFocusIndication(indication)
        if (!indication.hasMode()) {
            Log.status(TAG, "video focus indication with no mode; arbitration unchanged")
            return
        }
        val mode = indication.mode
        Log.status(TAG, "video focus is now $mode")
        onEvent(VideoEvent.FocusChanged(mode.name))
        // Regaining the screen needs a fresh keyframe; the head unit has nothing to decode
        // against otherwise and would show garbage until the next scheduled one.
        if (mode == VideoFocusMode.VIDEO_FOCUS_PROJECTED) encoder?.requestKeyFrame()
    }

    private fun onAck(payload: ByteArray) {
        // Flow control: the head unit has consumed frames. Nothing to do while we send
        // unthrottled, but parsing it confirms the session id lines up — and the ack
        // counter plus field3 entries are the sender-side sequence track of the stream.
        val ack =
            runCatching { MediaAck.parseFrom(payload) }.getOrElse {
                Log.status(TAG, "malformed video ack; ignoring", it)
                return
            }
        if (ack.sessionId != sessionId) {
            Log.status(TAG, "ack for session ${ack.sessionId}, expected $sessionId")
            onEvent(VideoEvent.AckMismatch(expected = sessionId, actual = ack.sessionId))
        } else {
            onEvent(
                VideoEvent.AckReceived(
                    ackSeq = if (ack.hasAck()) Integer.toUnsignedLong(ack.ack) else null,
                    extraCount = ack.field3Count,
                ),
            )
        }
    }

    private fun startStreaming() {
        val config = configuration
        val (width, height) = config?.codecResolution.dimensions()
        // Prefer a 30fps entry when the head unit offers one: several HUs
        // advertise 60 but only ack ~30, and the negotiated rate caps the frame
        // invalidator below. A non-positive entry falls back to 30.
        val frameRate = negotiateFrameRate(config).coerceIn(MIN_SANE_FPS, MAX_SANE_FPS)
        val density =
            config
                ?.density
                ?.takeIf { it > 0 }
                ?.coerceIn(MIN_DENSITY, MAX_DENSITY)
                ?: DEFAULT_DENSITY

        Log.status(TAG, "starting video ${width}x$height @$frameRate dpi $density")
        onEvent(VideoEvent.Setup(VideoInfo(width, height, frameRate, configurationIndex)))
        releasePreviousRenderPair()

        if (released) return
        sessionId = 0
        firstFrameSent = false
        val encoder = VideoEncoder(width, height, frameRate, onFrame = ::sendFrame)
        encoder.start()

        val surface = checkNotNull(encoder.surface) { "encoder produced no input surface" }
        val trusted =
            DisplayRoutePolicy.routeFor(
                holdsProjectionRole = MaosRoleStatus.isProjectionRoleHeld(context),
            ) == DisplayRouteKind.TRUSTED
        val carDisplay = startDisplayPair(width, height, density, frameRate, trusted, surface, encoder)
        this.encoder = encoder
        display = carDisplay
        activeDisplaySize = width to height
        dumpSurfaces(width, height, density, surface)
        onEvent(VideoEvent.SurfaceChanged(valid = true))
        mainHandler.post { startVsyncDrain(frameRate) }

        connection.send(
            channelId,
            GalMessage.Media.START_REQUEST,
            MediaStartRequest
                .newBuilder()
                .setSessionId(sessionId)
                .setConfigurationIndex(configurationIndex)
                .build()
                .toByteArray(),
        )
        streamStarted = true
        sendUpdateUiConfig()
    }

    private fun releasePreviousRenderPair() {
        val prevDisplay = display
        val prevEncoder = encoder
        display = null
        encoder = null
        activeDisplaySize = null
        if (prevDisplay != null || prevEncoder != null) {
            mainHandler.post {
                choreographer?.removeFrameCallback(vsyncCallback)
                choreographer = null
                prevDisplay?.stopFrameInvalidation()
                prevDisplay?.release()
                prevEncoder?.stop()
            }
        }
    }

    private fun startDisplayPair(
        width: Int,
        height: Int,
        density: Int,
        frameRate: Int,
        trusted: Boolean,
        surface: Surface,
        encoder: VideoEncoder,
    ): CarDisplay {
        val carDisplay = CarDisplay(context, width, height, density, trusted = trusted)
        var displayStarted = false
        try {
            wiring.applyInitial(carDisplay)
            carDisplay.show(surface)
            carDisplay.startFrameInvalidation(frameRate)
            displayStarted = true
        } finally {
            if (!displayStarted) {
                runCatching { carDisplay.release() }
                runCatching { encoder.stop() }
            }
        }
        return carDisplay
    }

    /**
     * Sends the 0x800A UI-config update for the live stream. Best-effort like
     * every post-START send: the socket may already be going away, and an
     * unanswered update is courtesy, not protocol -- never fail the session.
     */
    private fun sendUpdateUiConfig() {
        val (type, payload) =
            runCatching { VideoCodec.encodeUpdateUiConfig() }.getOrNull()
                ?: run {
                    Log.debug(TAG, "update-ui-config stub; skipping 0x800A")
                    return
                }
        runCatching { connection.send(channelId, type, payload) }
            .onFailure { Log.debug(TAG, "update-ui-config send dropped", it) }
    }

    /**
     * Arms the vsync drain chain on the main thread. Each tick drains whatever the
     * encoder produced and re-arms, so frames ride out at display cadence up to the
     * negotiated rate -- 60fps at 60Hz vsync -- instead of once per network pump.
     *
     * [negotiatedFps] is logged, not gated: the encoder itself paces output to its
     * configured rate, so the drain cannot oversend.
     */
    private fun startVsyncDrain(negotiatedFps: Int) {
        if (released || encoder == null) return
        val choreographer = Choreographer.getInstance()
        this.choreographer?.removeFrameCallback(vsyncCallback)
        this.choreographer = choreographer
        Log.status(TAG, "draining encoder at vsync cadence for ${negotiatedFps}fps video")
        choreographer.postFrameCallback(vsyncCallback)
    }

    /** One vsync tick: drain, count, re-arm. Main thread only. */
    private val vsyncCallback: Choreographer.FrameCallback =
        Choreographer.FrameCallback {
            if (released) return@FrameCallback
            pumpEncoder()
            if (!released) choreographer?.postFrameCallback(vsyncCallback)
        }

    /**
     * Dev-build validity dump of the render pair for the Phase 0 probe: virtual-display
     * geometry plus whether the encoder input surface is still live. R8 strips the
     * whole call from release builds via [BuildConfig.DEV_BUILD]; production logcat
     * stays quiet.
     */
    private fun dumpSurfaces(
        width: Int,
        height: Int,
        density: Int,
        surface: Surface,
    ) {
        if (!BuildConfig.DEV_BUILD) return
        Log.status(
            TAG,
            "render pair up: virtual display ${width}x$height dpi $density, " +
                "encoder input surface valid=${surface.isValid}",
        )
    }

    private fun sendFrame(
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
    ) {
        // Parked stream: keep draining so the codec never stalls, but hold the frames --
        // the car is showing its own UI. Regaining PROJECTED asks for a keyframe (see
        // [onFocus]) and the stream restarts cleanly.
        if (!connection.session.focus.shouldStreamVideo) return
        if (!firstFrameSent) {
            firstFrameSent = true
            onEvent(VideoEvent.FirstFrame)
        }
        framesOutSinceDrain++
        // Encode-to-send latency: codec timestamp (queue time, monotonic) vs now.
        // Clamped at zero — a late pump can drain a frame whose timestamp predates
        // the send by more than the stream age only on clock weirdness.
        val latencyUs =
            (SystemClock.elapsedRealtimeNanos() / 1_000 - info.presentationTimeUs)
                .coerceAtLeast(0)
        onEvent(
            VideoEvent.FrameSent(
                presentationTimeUs = info.presentationTimeUs,
                latencyUs = latencyUs,
            ),
        )
        if (info.size !in 1..MAX_VIDEO_FRAME_BYTES || buffer.remaining() < info.size) {
            Log.status(
                TAG,
                "dropping out-of-bounds video frame size=${info.size} remaining=${buffer.remaining()}",
            )
            return
        }
        val bytes = ByteArray(info.size)
        buffer.get(bytes)
        // Timestamped form: an 8-byte microsecond timestamp then the access unit. Codec
        // config (SPS/PPS) rides the same way, which is what a head unit expects first.
        val payload =
            ByteBuffer
                .allocate(Long.SIZE_BYTES + bytes.size)
                .putLong(info.presentationTimeUs)
                .put(bytes)
                .array()
        // sendFrame runs on the main-thread Choreographer callback: a sudden
        // head-unit disconnect raises IOException from the I/O thread, which
        // must never propagate uncaught onto the Android main thread.
        runCatching {
            connection.send(channelId, GalMessage.Media.DATA_WITH_TIMESTAMP, payload)
        }.onFailure {
            Log.status(TAG, "video frame send failed; pausing vsync drain", it)
            choreographer?.removeFrameCallback(vsyncCallback)
            choreographer = null
        }
    }

    /**
     * Pushes any encoded frames out. Called on the main thread at vsync cadence (see
     * [startVsyncDrain]), never from the connection's pump loop: the pump thread owns
     * reads while the connection's single I/O thread owns net/SSL, and sends queue
     * there without blocking the caller -- so no socket write ever runs on this
     * (main) thread.
     *
     * Emits a drain observation per vsync so the phone UI can tell "encoder idle"
     * (drains with nothing ready) from "frames flowing" ([VideoEvent.FrameSent]).
     */
    fun pumpEncoder() {
        // No encoder yet (channel open but setup/start still in flight): nothing to
        // drain and nothing to count — drains are scoped to the streaming session.
        val active = encoder ?: return
        framesOutSinceDrain = 0
        runCatching { active.drain() }
            .onFailure {
                Log.status(TAG, "video encoder drain failed; pausing vsync drain", it)
                choreographer?.removeFrameCallback(vsyncCallback)
                choreographer = null
            }
        onEvent(VideoEvent.EncoderDrained(framesOut = framesOutSinceDrain))
    }

    /**
     * Tears the render pair down on the main thread, ordered after the vsync chain:
     * callbacks are removed first, so no drain can run against a stopped codec, and
     * the pump thread never touches the codec. Fire-and-forget from any thread.
     *
     * Sends the shared 0x8002 STOP first (same empty `MediaStopRequest` the
     * audio sinks send via `AudioCodec.encodeStop` -- the `jdk` sink shape is
     * one wire message on every media channel), so the head unit releases a
     * live stream rather than timing it out. Gated on [streamStarted]: a
     * never-started channel parts with no STOP, like a never-bound input.
     */
    fun release() {
        released = true
        if (streamStarted) {
            streamStarted = false
            val (type, payload) = AudioCodec.encodeStop()
            runCatching { connection.send(channelId, type, payload) }
        }
        mainHandler.post {
            choreographer?.removeFrameCallback(vsyncCallback)
            choreographer = null
            display?.stopFrameInvalidation()
            display?.release()
            display = null
            activeDisplaySize = null
            encoder?.stop()
            encoder = null
            onEvent(VideoEvent.SurfaceChanged(valid = false))
        }
    }

    /**
     * Rate selection for the accepted config: its own rate wins when sane;
     * otherwise a 30fps sibling from the same offered list wins over the
     * flat 30 fallback, so a rate-less entry still streams at a sane cadence.
     * Wire truth: `VideoConfiguration.frame_rate = 2` (gal/services.proto).
     *
     * The sanity floor matters: DHU 2.0 offers `VIDEO_800x480 @1`, a bogus
     * rate it does not actually ack at. Honoring it paces both the encoder
     * hint and the frame invalidator to 1fps -- the ~1fps bug by negotiation
     * rather than starvation. Anything below [MIN_SANE_FPS] is treated as
     * "no usable rate" and overridden to 30 with a log.
     */
    private fun negotiateFrameRate(accepted: VideoConfiguration?): Int {
        accepted?.frameRate?.takeIf { it >= MIN_SANE_FPS }?.let { return it }
        val sibling = service.mediaSink.videoConfigsList.firstOrNull { it.frameRate == DEFAULT_FRAME_RATE }
        if (sibling != null) {
            Log.status(TAG, "accepted config reports no usable rate; using offered 30fps entry")
            configuration = sibling
            return DEFAULT_FRAME_RATE
        }
        Log.status(
            TAG,
            "accepted config reports rate ${accepted?.frameRate}; forcing 30fps " +
                "(no 30fps sibling offered)",
        )
        return DEFAULT_FRAME_RATE
    }

    /**
     * One-line dump of every offered `video_configs[]` entry for the Phase 0
     * probe: resolution enum, rate, density, and which index the head unit
     * picked. Dev builds only; release logcat stays quiet like [dumpSurfaces].
     */
    private fun logOfferedConfigs(
        offered: List<VideoConfiguration>,
        accepted: Int,
    ) {
        if (!BuildConfig.DEV_BUILD) return
        val entries =
            offered.mapIndexed { index, config ->
                "$index:${config.codecResolution}:@${config.frameRate}:dpi${config.density}" +
                    if (index == accepted) "*" else ""
            }
        Log.status(TAG, "offered video configs [${entries.joinToString(", ")}]")
    }

    private fun VideoResolution?.dimensions(): Pair<Int, Int> =
        when (this) {
            VideoResolution.VIDEO_1280x720 -> DIM_1280 to DIM_720
            VideoResolution.VIDEO_1920x1080 -> DIM_1920 to DIM_1080
            VideoResolution.VIDEO_2560x1440 -> DIM_2560 to DIM_1440
            VideoResolution.VIDEO_3840x2160 -> DIM_3840 to DIM_2160
            VideoResolution.VIDEO_720x1280 -> DIM_720 to DIM_1280
            VideoResolution.VIDEO_1080x1920 -> DIM_1080 to DIM_1920
            VideoResolution.VIDEO_1440x2560 -> DIM_1440 to DIM_2560
            VideoResolution.VIDEO_2160x3840 -> DIM_2160 to DIM_3840
            // 800x480 is the DHU default and a sane fallback for anything unrecognised.
            else -> DIM_800 to DIM_480
        }

    private companion object {
        const val TAG = "MaAuto.Video"

        /** Radix for hex message-id logging. */
        const val HEX_RADIX = 16

        /** `MediaSetupRequest.media_type`: 1 audio, 3 video. */
        const val MEDIA_TYPE_VIDEO = 3
        const val DEFAULT_FRAME_RATE = 30
        const val DEFAULT_DENSITY = 160

        /** Pixel dimensions by value; shared across the resolution table above. */
        const val DIM_720 = 720
        const val DIM_480 = 480
        const val DIM_800 = 800
        const val DIM_1080 = 1080
        const val DIM_1280 = 1280
        const val DIM_1440 = 1440
        const val DIM_1920 = 1920
        const val DIM_2160 = 2160
        const val DIM_2560 = 2560
        const val DIM_3840 = 3840

        /**
         * Floor for an offered rate we will honor. Below this the head unit
         * is not telling the truth about its cadence (DHU 2.0 offers @1fps
         * and acks far faster), so the stream forces 30 instead.
         */
        const val MIN_SANE_FPS = 15
        const val MAX_SANE_FPS = 60
        const val MIN_DENSITY = 120
        const val MAX_DENSITY = 640
        const val MAX_VIDEO_FRAME_BYTES = 2 * 1024 * 1024
    }
}

/**
 * Where a video channel's car now-playing card reads from and writes to.
 * [get] returns the latest snapshot (or null before the session reports);
 * [onTap] toggles phone playback when the card is tapped, locally or via ch8.
 */
data class NowPlayingSource(
    val get: () -> NowPlayingInfo?,
    val onTap: () -> Unit,
)

/**
 * Prev/next transport callbacks for the media card's action row. Stored
 * beside [NowPlayingSource] so late wiring reaches an already-up display.
 */
data class TransportCallbacks(
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
)

/**
 * Call-card actions for the projected call card. Stored beside the call
 * source so displays created later still get them.
 */
data class CallActions(
    val onAnswer: () -> Unit,
    val onEnd: () -> Unit,
    val onHold: () -> Unit,
    val onMute: () -> Unit,
)
