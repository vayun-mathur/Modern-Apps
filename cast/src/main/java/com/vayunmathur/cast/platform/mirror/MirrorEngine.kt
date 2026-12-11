package com.vayunmathur.cast.platform.mirror

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.vayunmathur.library.log.Log
import android.view.Surface
import com.vayunmathur.cast.platform.remotedisplay.CastSystemDisplay
import com.vayunmathur.cast.network.CastUdpTransport
import com.vayunmathur.cast.protocol.NegotiatedStream
import com.vayunmathur.cast.protocol.Negotiation
import com.vayunmathur.cast.protocol.HeartbeatWatchdog
import com.vayunmathur.cast.protocol.ReceiverFeedback
import com.vayunmathur.cast.protocol.SessionTimeouts
import com.vayunmathur.cast.protocol.Rtcp
import com.vayunmathur.cast.protocol.StreamKind
import com.vayunmathur.cast.protocol.StreamingSession
import com.vayunmathur.cast.protocol.VideoCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "MirrorEngine"

/** How often a sender report goes out; roughly openscreen's cadence. */
private const val SENDER_REPORT_INTERVAL_MS = 500L

/** Seconds between the NTP epoch (1900) and the Unix epoch (1970). */
private const val NTP_UNIX_OFFSET_SECONDS = 2_208_988_800L

private const val FRAME_POLL_MS = 4L
private const val RTCP_POLL_MS = 20L
private const val STATS_LOG_INTERVAL_MS = 1_000L

/**
 * The most often the encoder may be asked for a key frame.
 *
 * Matches the receiver's own resync interval: it reports every 50 ms, so an unsynchronised session asks
 * twenty times a second, and every one of those is a `setParameters` call on a hardware encoder that
 * can produce at most one key frame per ask anyway.
 */
private const val KEY_FRAME_REQUEST_INTERVAL_MS = 500L

/**
 * How long a codec that needs its configuration sent out of band has to produce it, **measured from
 * the encoder's first output rather than from `start()`.**
 *
 * A surface-input encoder produces nothing at all until a frame has been drawn into its surface, so a
 * clock started at `start()` would be timing the *content*, not the codec. For screen mirroring that is
 * milliseconds - the `VirtualDisplay` is attached immediately - but a [MirrorSource.Content] session
 * hands its surface out over Binder and the client may legitimately take seconds to draw its first
 * frame, which would fail a perfectly healthy AV1 session and demote AV1 for that TV.
 *
 * Timed from the first frame instead, the condition is the one that is actually wrong: frames are
 * flowing and no configuration came with them.
 */
private const val CODEC_CONFIG_TIMEOUT_MS = 2_000L

/**
 * How long the video encoder has to produce **anything at all**, measured from `start()`.
 *
 * [CODEC_CONFIG_TIMEOUT_MS] deliberately cannot catch this: its clock begins at the first output, so
 * an encoder that emits nothing ever leaves it disarmed for the life of the session. What that looked
 * like was a cast with audio playing, a black picture, and no failure at either end - the receiver's
 * own 5 s bound only exists for a codec whose configuration travels out of band, so for H.265 there
 * was nothing anywhere to notice.
 *
 * **Deliberately longer than the receiver's bound**, so this never pre-empts it. For AV1 the TV still
 * says `BYE missing codec config` first and the codec is still demoted for that TV, which is the
 * correct attribution and the thing that makes the next session work. This is the net underneath, for
 * the cases the receiver structurally cannot see - and it is generous because a
 * [MirrorSource.Content] client hands its surface out over Binder and may legitimately be slow to draw.
 */
private const val NO_VIDEO_OUTPUT_TIMEOUT_MS = 12_000L

/** The NTP timestamp layout: 32 bits of seconds since 1900, then 32 bits of fraction. */
private const val NTP_FRACTION_BITS = 32

private const val MILLIS_PER_SECOND = 1000L

/** Index of the write end in the pair `createPipe` returns; the read end is ours. */
private const val PIPE_WRITE_INDEX = 1
private const val PIPE_READ_INDEX = 0

/** Bits per megabit, for turning a bitrate into a log line. */
private const val BITS_PER_MEGABIT = 1_000_000.0

/** What could not be started, so the UI can say so rather than looking broken. */
data class MirrorDegradation(
    val videoUnavailable: Boolean = false,
    val audioUnavailable: Boolean = false,
)

/** Why mirroring could not start, or stopped. */
enum class MirrorStopReason {
    Udp,
    NoEncoders,
    ReceiverGone,

    /**
     * The encoder never produced the codec configuration the chosen codec needs sent out of band.
     *
     * Distinct from [NoEncoders] because the answer is different: the encoder started, so the codec is
     * the thing at fault, and the recovery is to remember that and start the next session at H.265.
     */
    CodecConfig,

    /**
     * The encoder started and then produced no output whatever.
     *
     * **Distinct from [CodecConfig], and the distinction is an attribution.** That one means frames are
     * flowing and the configuration did not come with them, which is the codec's fault and is
     * remembered against the TV. This one cannot say whose fault it is: an encoder that emits nothing
     * and a source that draws nothing look identical from here, and demoting a codec on that evidence
     * would eventually demote every codec and leave the device unable to cast at all. So it fails the
     * session, says so, and remembers nothing.
     */
    NoVideoOutput,
}

/**
 * The running mirror: capture and encode in, RTP out, RTCP back.
 *
 * Holds no protocol knowledge - [StreamingSession] decides what to retransmit, `RtpPacketizer` decides
 * byte layout, [StreamSender] does the per-stream work. This class is the part that cannot be
 * unit-tested, so it is kept to the wiring and two loops.
 *
 * [source] is the only thing that differs between mirroring the screen and streaming another app's
 * content: with [MirrorSource.Screen] a `VirtualDisplay` writes into the encoder's input surface and
 * `AudioPlaybackCapture` supplies the PCM; with [MirrorSource.Content] the input surface is **handed
 * out** through [contentSurface] and the PCM arrives through [audioWriteEnd]'s pipe. Everything after
 * that point - the same [VideoEncoder], the same [StreamSender], the same RTCP loop - is shared.
 *
 * [receiverHost] is passed in because `STREAM_READY` carries only a port; the address is the one the
 * control channel is already talking to.
 *
 * The context is reduced to the application context on the way in: this is reachable from
 * `CastController`, which is an object, so holding the Service that started mirroring would outlive it.
 * Only `WindowManager` metrics are read from it, which the application context serves fine.
 */
class MirrorEngine(
    context: Context,
    private val source: MirrorSource,
    private val receiverHost: String,
    private val negotiation: Negotiation,
    private val geometry: CaptureGeometry,
    /** The negotiated codec, chosen against both ends' hardware before the stream was configured. */
    private val videoCodec: VideoCodec,
    /** The negotiated frame rate, which is the TV's cap rather than a fixed 30. */
    private val frameRate: Float,
    private val onDegraded: (MirrorDegradation) -> Unit,
    private val onStopped: (MirrorStopReason) -> Unit,
    /**
     * The video codec configuration, to be put on the control channel.
     *
     * Called from the encoder loop when it first appears and from the RTCP loop on every key-frame
     * request, so the implementation has to serialise its own access to the socket.
     */
    private val onCodecConfig: (ByteArray) -> Unit = {},
) {

    private val appContext: Context = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Concurrent because the RTCP loop iterates it while [stop] clears it, and the encoder loops
     * populate it during [start].
     */
    private val senders = ConcurrentHashMap<StreamKind, StreamSender>()

    private var videoJob: Job? = null
    private var audioJob: Job? = null
    private var rtcpJob: Job? = null

    private var transport: CastUdpTransport? = null
    private var capture: ScreenCapture? = null
    private var videoEncoder: VideoEncoder? = null
    private var audioEncoder: AudioStream? = null

    /**
     * The encoder's input surface, for a [MirrorSource.Content] session to draw into. Null for
     * screen mirroring, where a `VirtualDisplay` already owns it.
     *
     * Valid only between a successful [start] and [stop]: [VideoEncoder.release] releases it, which is
     * correct - the client holds its own Binder-duplicated copy and must not release that one.
     */
    var contentSurface: Surface? = null
        private set

    /**
     * The write end of the PCM pipe, for a [MirrorSource.Content] session that asked for audio.
     *
     * **The caller must close it once it has been sent.** A `ParcelFileDescriptor` is duplicated by
     * the Binder transaction, so keeping this copy open would hold the pipe open from our side and the
     * read end would never see the client stop writing.
     */
    var audioWriteEnd: ParcelFileDescriptor? = null
        private set

    /**
     * Hex-dump every packet, and log throughput once a second.
     *
     * Settable from [CastController] via a debug switch, because a pipeline that can only be
     * diagnosed by reading it is a pipeline that cannot be diagnosed.
     */
    var hexDump: Boolean = false

    /** Counts inbound RTCP so a run can be told apart from one where nothing came back. */
    private var feedbackPackets = 0L
    private var unmatchedPackets = 0L

    /**
     * When a key frame was last actually asked of the encoder, and how many asks were folded into it.
     *
     * The count is logged rather than dropped silently: a run of thousands means the receiver is
     * unsynchronised and staying that way, which is a different fault from ordinary packet loss and
     * would otherwise be invisible now that the per-request log line is gone.
     */
    private var lastKeyFrameRequest = Long.MIN_VALUE
    private var coalescedKeyFrameRequests = 0L

    fun start(): Boolean {
        val udp = CastUdpTransport(receiverHost, negotiation.udpPort)
        udp.hexDump = hexDump
        if (!udp.open()) {
            releaseResources()
            onStopped(MirrorStopReason.Udp)
            return false
        }
        transport = udp

        val videoStream = negotiation.video
        val audioStream = negotiation.audio
        val videoUnavailable = videoStream != null && !startVideo(videoStream, udp)
        val audioUnavailable = audioStream != null && !startAudio(audioStream, udp)

        if (senders.isEmpty()) {
            releaseResources()
            onStopped(MirrorStopReason.NoEncoders)
            return false
        }
        if (videoUnavailable || audioUnavailable) {
            onDegraded(MirrorDegradation(videoUnavailable, audioUnavailable))
        }
        startRtcp(udp)
        return true
    }

    private fun startVideo(stream: NegotiatedStream, udp: CastUdpTransport): Boolean {
        val encoder = VideoEncoder(
            codec = videoCodec,
            width = geometry.width,
            height = geometry.height,
            frameRate = frameRate,
            bitRate = geometry.bitRate,
            onCodecConfig = onCodecConfig,
        )
        if (!encoder.start()) return false
        val surface = encoder.inputSurface
        if (surface == null) {
            encoder.release()
            return false
        }
        if (!attachVideoSource(encoder, surface)) return false
        logStreamStart()
        videoEncoder = encoder
        val sender = StreamSender(stream, udp, StreamingSession())
        senders[StreamKind.Video] = sender
        videoJob = scope.launch { drainVideoLoop(encoder, sender) }
        return true
    }

    /**
     * The one branch: mirror the screen into the surface, or hand it to whoever asked for it.
     *
     * False when the platform refused, with nothing left held.
     */
    private fun attachVideoSource(encoder: VideoEncoder, surface: Surface): Boolean = when (source) {
        is MirrorSource.Screen -> attachScreen(encoder, surface, source)
        is MirrorSource.SystemDisplay -> attachDesktop(encoder, surface, source)
        is MirrorSource.Content -> {
            contentSurface = surface
            true
        }
    }

    private fun attachScreen(
        encoder: VideoEncoder,
        surface: Surface,
        screenSource: MirrorSource.Screen,
    ): Boolean {
        val screen = ScreenCapture(screenSource.projection)
        if (!screen.start(surface, geometry)) {
            encoder.release()
            screen.release()
            return false
        }
        capture = screen
        return true
    }

    private fun attachDesktop(
        encoder: VideoEncoder,
        surface: Surface,
        desktopSource: MirrorSource.SystemDisplay,
    ): Boolean {
        // Same shape as ScreenCapture on purpose, but a system display rather than a
        // mirror of the phone. The id is written back onto the source so the caller can
        // publish it to the route - the framework will not go looking for it.
        //
        // **Reused when the source already has one**, which is what a re-negotiation after
        // a resolution change looks like from here: the display is the user's desktop and
        // survives the encoder being rebuilt around it. Only its surface moves.
        val existing = desktopSource.display
        if (existing != null) {
            if (!existing.attach(surface)) {
                encoder.release()
                return false
            }
            return true
        }
        val desktop = CastSystemDisplay(appContext)
        if (!desktop.start(surface, geometry, desktopSource.receiverId, desktopSource.supportedModes)) {
            encoder.release()
            desktop.release()
            return false
        }
        desktopSource.display = desktop
        desktopSource.displayId = desktop.displayId
        return true
    }

    private fun logStreamStart() {
        Log.status(
            TAG,
            "streaming ${videoCodec.label} ${geometry.width}x${geometry.height} " +
                "@ ${geometry.bitRate / BITS_PER_MEGABIT} Mbit/s" +
                if (source.appLabel.isEmpty()) "" else " from ${source.appLabel}",
        )
    }

    private suspend fun drainVideoLoop(encoder: VideoEncoder, sender: StreamSender) {
        // A system display is a pending connection until the user picks mirror or desktop, so
        // it is legitimately blank for as long as they take to answer.
        val watchForNoOutput = source !is MirrorSource.SystemDisplay
        val tracker = VideoOutputTracker(watchForNoOutput)
        // The launch's own context, not an extension receiver: this is called from a plain
        // `scope.launch`, and a member extension's implicit receiver does not satisfy the
        // `isActive` lookup here.
        while (currentCoroutineContext().isActive) {
            val chunks = encoder.drain()
            if (chunks.isEmpty()) {
                if (tracker.noteIdle()) {
                    onStopped(MirrorStopReason.NoVideoOutput)
                    return
                }
                delay(FRAME_POLL_MS)
                continue
            }
            tracker.noteOutput()
            // Checked here rather than in a coroutine of its own, because this loop is already
            // running at frame cadence and the encoder it is draining is the thing being watched.
            if (isMissingCodecConfig(encoder, tracker.firstOutputAt)) return
            for (chunk in chunks) sender.send(chunk)
        }
    }

    private fun isMissingCodecConfig(encoder: VideoEncoder, firstOutputAt: Long): Boolean {
        if (!videoCodec.needsCodecConfig ||
            encoder.hasCodecConfig ||
            SystemClock.elapsedRealtime() - firstOutputAt < CODEC_CONFIG_TIMEOUT_MS
        ) {
            return false
        }
        Log.status(
            TAG,
            "${videoCodec.label} has produced ${CODEC_CONFIG_TIMEOUT_MS}ms of frames " +
                "and no codec config; the TV can never start its decoder",
        )
        onStopped(MirrorStopReason.CodecConfig)
        return true
    }

    /**
     * When the encoder first produced anything, which is what the codec-config watchdog is
     * timed from. Zero until then, so a session whose content has not started drawing yet is
     * simply waiting rather than failing.
     */
    private inner class VideoOutputTracker(private val watchForNoOutput: Boolean) {
        var firstOutputAt = 0L
            private set
        private val startedAt = SystemClock.elapsedRealtime()

        fun noteOutput() {
            if (firstOutputAt == 0L) firstOutputAt = SystemClock.elapsedRealtime()
        }

        /**
         * True when the encoder has produced nothing for long enough to call it wedged.
         *
         * The one condition the codec-config watchdog cannot reach, because its
         * clock never starts. See [NO_VIDEO_OUTPUT_TIMEOUT_MS].
         *
         * Disarmed for a system display, which is created as a pending connection and
         * composes nothing at all until the user answers the mirror-or-desktop dialog.
         * That is an unbounded wait on a person, so a fixed deadline here would end
         * the session while the sheet was still on screen.
         */
        fun noteIdle(): Boolean {
            if (!watchForNoOutput ||
                firstOutputAt != 0L ||
                SystemClock.elapsedRealtime() - startedAt < NO_VIDEO_OUTPUT_TIMEOUT_MS
            ) {
                return false
            }
            Log.status(
                TAG,
                "${videoCodec.label} produced no output at all in " +
                    "${NO_VIDEO_OUTPUT_TIMEOUT_MS}ms; either the encoder is wedged or " +
                    "nothing is being drawn into its surface",
            )
            return true
        }
    }

    private fun startAudio(stream: NegotiatedStream, udp: CastUdpTransport): Boolean {
        val encoder = when (source) {
            is MirrorSource.Screen -> AudioEncoder(source.projection)
            // Desktop mode has no MediaProjection to scope a capture with, so audio comes from
            // REMOTE_SUBMIX instead - the platform's own remote-display audio source. Same
            // encoder, different source; see AudioEncoder for what differs.
            is MirrorSource.SystemDisplay -> AudioEncoder(projection = null)
            is MirrorSource.Content -> {
                if (!source.wantAudio) return false
                val pipe = try {
                    ParcelFileDescriptor.createPipe()
                } catch (e: IOException) {
                    Log.status(TAG, "could not create the PCM pipe", e)
                    return false
                }
                audioWriteEnd = pipe[PIPE_WRITE_INDEX]
                PcmAudioEncoder(pipe[PIPE_READ_INDEX])
            }
        }
        if (!encoder.start()) {
            encoder.release()
            runCatching { audioWriteEnd?.close() }
            audioWriteEnd = null
            return false
        }
        audioEncoder = encoder
        val sender = StreamSender(stream, udp, StreamingSession())
        senders[StreamKind.Audio] = sender
        audioJob = scope.launch {
            while (isActive) {
                val chunks = encoder.pump()
                for (chunk in chunks) sender.send(chunk)
                if (chunks.isEmpty()) delay(FRAME_POLL_MS)
            }
        }
        return true
    }

    /**
     * Sender reports out, feedback in.
     *
     * One loop for both directions because they share one socket, and because a report is cheap
     * enough that polling for feedback at report cadence needs no second coroutine.
     */
    private fun startRtcp(udp: CastUdpTransport) {
        rtcpJob = scope.launch {
            val state = RtcpLoopState()
            val watchdog = HeartbeatWatchdog(SessionTimeouts.HEARTBEAT_TIMEOUT_MS)
            watchdog.arm(SystemClock.elapsedRealtime())
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                state.maybeSendReports(now, udp)
                state.maybeLogStats(now, udp)
                val before = feedbackPackets + unmatchedPackets
                drainFeedback(udp)
                if (feedbackPackets + unmatchedPackets != before) watchdog.note(now)
                // A receiver whose port has gone unreachable is not coming back, and spinning at it
                // forever hides the failure from the user behind a notification that says
                // "Mirroring your screen".
                if (udp.receiverGone) {
                    Log.status(TAG, "the receiver stopped listening; ending the mirror")
                    onStopped(MirrorStopReason.ReceiverGone)
                    return@launch
                }
                // Half-dead peer: UDP sends succeed (no ICMP) but no feedback
                // has arrived for a heartbeat lifetime. Fail fast instead of
                // mirroring into the void until the control read expires.
                // Only once frames have actually flowed, so a slow start is safe.
                if (!watchdog.isAlive(now) && senders.values.any { it.stats.packets > 0 }) {
                    Log.status(
                        TAG,
                        "no RTCP feedback for ${watchdog.silenceMs(now)}ms; ending the mirror",
                    )
                    onStopped(MirrorStopReason.ReceiverGone)
                    return@launch
                }
                delay(RTCP_POLL_MS)
            }
        }
    }

    private inner class RtcpLoopState {
        private var lastReport = Long.MIN_VALUE
        private var lastStatsLog = Long.MIN_VALUE

        fun maybeSendReports(now: Long, udp: CastUdpTransport) {
            if (lastReport != Long.MIN_VALUE && now - lastReport < SENDER_REPORT_INTERVAL_MS) return
            lastReport = now
            sendSenderReports(udp)
        }

        fun maybeLogStats(now: Long, udp: CastUdpTransport) {
            if (lastStatsLog != Long.MIN_VALUE && now - lastStatsLog < STATS_LOG_INTERVAL_MS) return
            lastStatsLog = now
            logStreamStats(udp)
        }
    }

    private fun sendSenderReports(udp: CastUdpTransport) {
        for ((kind, sender) in senders) {
            reportForSender(udp, kind, sender)
        }
    }

    private fun reportForSender(udp: CastUdpTransport, kind: StreamKind, sender: StreamSender) {
        val stream = negotiation.streams.firstOrNull { it.kind == kind }
        if (stream == null) return
        val stats = sender.stats
        // Nothing has been sent yet, so there is no clock mapping to report.
        if (stats.lastSentAtMillis == 0L) return
        udp.send(
            Rtcp.senderReport(
                senderSsrc = stream.senderSsrc,
                // Paired with the RTP timestamp captured at the same instant, not
                // with the current clock.
                ntpTimestamp = ntpTimestamp(stats.lastSentAtMillis),
                rtpTimestamp = stats.lastRtpTimestamp,
                packetCount = stats.packets,
                octetCount = stats.octets,
            ),
        )
    }

    private fun logStreamStats(udp: CastUdpTransport) {
        // The single most useful line for diagnosing "the TV is black": whether packets are
        // leaving, and whether the receiver is answering. Feedback arriving at all proves it
        // is parsing our RTP, which halves the search space.
        val summary = senders.entries.joinToString(" ") { (kind, sender) ->
            "$kind=${sender.stats.packets}pkt/${sender.stats.octets}B"
        }
        Log.status(
            TAG,
            "$summary feedback=$feedbackPackets unmatchedRtcp=$unmatchedPackets " +
                "sendFailures=${udp.sendFailures}" +
                if (coalescedKeyFrameRequests > 0) {
                    " keyFrameAsks=$coalescedKeyFrameRequests coalesced"
                } else {
                    ""
                },
        )
        coalescedKeyFrameRequests = 0
    }

    private fun drainFeedback(udp: CastUdpTransport) {
        var packet = udp.receive()
        while (packet != null) {
            handleFeedback(packet)
            packet = udp.receive()
        }
    }

    /**
     * Route one datagram to whichever stream it is feedback for.
     *
     * The SSRC pair identifies the stream, so a packet that matches neither is not ours and is
     * dropped without comment - a receiver also sends receiver reports and event logs we ignore.
     */
    private fun handleFeedback(packet: ByteArray) {
        for (stream in negotiation.streams) {
            val matched = matchStream(packet, stream) ?: continue
            onMatchedFeedback(stream, matched.sender, matched.feedback)
            return
        }
        // Receiver reports and event logs also arrive here and are none of our business, but a run
        // where *everything* is unmatched means the SSRC pairing is wrong.
        unmatchedPackets++
    }

    private data class MatchedFeedback(val sender: StreamSender, val feedback: ReceiverFeedback)

    private fun matchStream(packet: ByteArray, stream: NegotiatedStream): MatchedFeedback? {
        val sender = senders[stream.kind] ?: return null
        val feedback = Rtcp.parse(
            packet = packet,
            receiverSsrc = stream.receiverSsrc,
            senderSsrc = stream.senderSsrc,
            maxFrameId = sender.lastFrameId,
        ) ?: return null
        return MatchedFeedback(sender, feedback)
    }

    private fun onMatchedFeedback(
        stream: NegotiatedStream,
        sender: StreamSender,
        feedback: ReceiverFeedback,
    ) {
        feedbackPackets++
        if (hexDump) {
            Log.status(
                TAG,
                "${stream.kind} feedback checkpoint=${feedback.checkpoint} " +
                    "nacks=${feedback.nacks.size} acks=${feedback.ackedFrames.size} " +
                    "pli=${feedback.pictureLoss} playoutDelay=${feedback.playoutDelayMs}",
            )
        }
        val recovery = sender.onFeedback(feedback)
        sender.retransmit(recovery.retransmissions)
        if (stream.kind == StreamKind.Video &&
            (recovery.needsKeyFrame || feedback.pictureLoss)
        ) {
            // Either the receiver asked outright (PLI) or it has fallen further behind than the
            // retransmit buffer can repair. A key frame is the only way out of both.
            //
            // **Coalesced, because a receiver can ask far faster than an encoder can answer.** The
            // receiver reports every 50 ms, so a session it considers unsynchronised produces
            // twenty of these a second - and each one is a `setParameters` on the encoder.
            // Measured: fifteen seconds of that while playback was paused left the encoder
            // unable to produce a picture even after frames started arriving again. One request
            // per interval is all an encoder can act on anyway; the rest are the same request.
            requestKeyFrameCoalesced(feedback.pictureLoss)
        }
    }

    private fun requestKeyFrameCoalesced(pictureLoss: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (lastKeyFrameRequest == Long.MIN_VALUE || now - lastKeyFrameRequest >= KEY_FRAME_REQUEST_INTERVAL_MS) {
            lastKeyFrameRequest = now
            Log.status(TAG, "key frame requested (pli=$pictureLoss)")
            videoEncoder?.requestKeyFrame()
        } else {
            coalescedKeyFrameRequests++
        }
    }

    /**
     * Stop everything, in an order that does not race.
     *
     * The loops are cancelled **and joined** under [NonCancellable] before anything they touch is
     * released: they call into `MediaCodec` and `AudioRecord` directly, and releasing either
     * underneath a thread parked inside it is a native-side crash rather than a catchable
     * exception.
     */
    suspend fun stop() {
        val jobs = listOfNotNull(videoJob, audioJob, rtcpJob)
        videoJob = null
        audioJob = null
        rtcpJob = null
        withContext(NonCancellable) {
            for (job in jobs) job.cancel()
            for (job in jobs) job.join()
        }
        releaseResources()
    }

    private fun releaseResources() {
        // The capture goes before the encoder: it is what is writing into the encoder's surface.
        //
        // **A `MirrorSource.SystemDisplay`'s display is deliberately not released here.** It
        // belongs to the session rather than to this engine, so that re-negotiating a new
        // resolution can rebuild the encoder underneath a desktop that stays exactly where it is.
        // `CastController.stopEngine` releases it when the session itself ends.
        capture?.release()
        videoEncoder?.release()
        audioEncoder?.release()
        transport?.close()
        // Only our own copy; the client's Binder-duplicated one is closed when the client goes away.
        runCatching { audioWriteEnd?.close() }
        capture = null
        videoEncoder = null
        audioEncoder = null
        transport = null
        contentSurface = null
        audioWriteEnd = null
        senders.clear()
        scope.cancel()
    }

    /** 32 bits of seconds since 1900, then 32 bits of fraction. */
    private fun ntpTimestamp(millis: Long): Long {
        val seconds = millis / MILLIS_PER_SECOND + NTP_UNIX_OFFSET_SECONDS
        val fraction = (millis % MILLIS_PER_SECOND) * (1L shl NTP_FRACTION_BITS) / MILLIS_PER_SECOND
        return (seconds shl NTP_FRACTION_BITS) or fraction
    }
}
