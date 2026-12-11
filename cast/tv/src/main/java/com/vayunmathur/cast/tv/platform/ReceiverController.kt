package com.vayunmathur.cast.tv.platform

import android.content.Context
import android.os.Build
import android.view.Surface
import com.vayunmathur.cast.protocol.Bye
import com.vayunmathur.cast.protocol.ContentSession
import com.vayunmathur.cast.protocol.DecoderLimits
import com.vayunmathur.cast.protocol.Hello
import com.vayunmathur.cast.protocol.NowPlaying
import com.vayunmathur.cast.protocol.PROTOCOL_VERSION
import com.vayunmathur.cast.protocol.PairingGate
import com.vayunmathur.cast.protocol.Ping
import com.vayunmathur.cast.protocol.PlaybackAction
import com.vayunmathur.cast.protocol.PlaybackCommand
import com.vayunmathur.cast.protocol.PlaybackState
import com.vayunmathur.cast.protocol.ProtocolBase64
import com.vayunmathur.cast.protocol.SealedSecret
import com.vayunmathur.cast.protocol.SecretSealing
import com.vayunmathur.cast.protocol.SessionKeys
import com.vayunmathur.cast.protocol.StreamConfig
import com.vayunmathur.cast.protocol.Transcript
import com.vayunmathur.cast.protocol.TvIdentity
import com.vayunmathur.cast.protocol.VideoCodecConfig
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.library.log.Log
import java.io.IOException
import java.net.DatagramSocket
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ReceiverController"

/** One press of the remote's volume key. Sixteen steps end to end, which is what a TV usually offers. */
private const val VOLUME_STEP = 1f / 16f

/** Upper bound on an out-of-band codec configuration record (av1C / sequence header OBU). */
private const val MAX_CODEC_CONFIG_BYTES = 64 * 1024

/** Maximum accepted length for a peer's stable sender identifier. */
private const val MAX_SENDER_ID_LENGTH = 128

/**
 * The single owner of the live receiving session.
 *
 * An object rather than ViewModel-owned state, for exactly the reason `:cast`'s `CastController` is:
 * `ReceiverService` keeps the sockets alive while nothing is on screen, and both `MainActivity` and
 * `MirrorActivity` observe the same session while neither reliably outlives the other.
 *
 * **One phone at a time, and a second connection is refused rather than swapped in.** A TV has one
 * screen, and letting any device on the LAN displace a running session would be a denial of service
 * with no authentication needed to mount it. A phone that dies is cleared by the control socket's read
 * timeout rather than by making that trade.
 */
object ReceiverController {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.error(TAG, "uncaught coroutine failure in receiver controller", throwable)
    }

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private val lifecycleLock = Any()

    internal val mutableState = MutableStateFlow(ReceiverUiState())
    val state: StateFlow<ReceiverUiState> = mutableState.asStateFlow()

    @Volatile
    internal var advertiser: ReceiverAdvertiser? = null
    @Volatile
    internal var serverSocket: ServerSocket? = null
    @Volatile
    internal var mediaSocket: DatagramSocket? = null
    @Volatile
    internal var acceptJob: Job? = null
    @Volatile
    internal var sessionJob: Job? = null
    @Volatile
    internal var mediaJob: Job? = null
    @Volatile
    internal var drainingMediaJob: Job? = null

    /**
     * The surface `MirrorActivity` owns, when it has one.
     *
     * Video is **dropped rather than buffered** until it exists, and dropped before it reaches the
     * receiver session - see `MediaReceiver.pump`. Volatile because the media loop reads it while the
     * Activity's callbacks write it.
     */
    @Volatile
    internal var surface: Surface? = null

    /**
     * The player for a served content session, or null when there is not one.
     *
     * Volatile because the Activity's surface callbacks read it while the session coroutine writes
     * it. Its own field rather than a branch inside the media loop: a served session has no RTP, no
     * decoder and no playout queue, so there is nothing for that loop to do.
     */
    @Volatile
    internal var contentPlayer: ContentPlayer? = null

    /** The frame size the phone said it would send, so the Activity can letterbox to it. */
    @Volatile
    var frameWidth: Int = 0
        internal set

    @Volatile
    var frameHeight: Int = 0
        internal set

    /**
     * The video codec configuration the phone sent, for a codec that cannot carry it in-band.
     *
     * Volatile because the control coroutine writes it while the media loop reads it, and cleared only
     * when a new session begins. **Deliberately not cleared when the decoder is released**: a surface
     * loss - a rotation - releases the decoder and rebuilds it, and a field cleared on the way past
     * would leave the replacement waiting for bytes that are only emitted once per encoder, wedging the
     * session for good.
     */
    @Volatile
    internal var videoCodecConfig: ByteArray? = null

    /**
     * The output gain the phone last asked for, 0..1.
     *
     * A field rather than a call into [AudioPlayer], because that object belongs to the media loop
     * outright - see `pump`. The loop picks this up on its next pass, which is at most one socket
     * timeout away and imperceptible for a volume change.
     */
    @Volatile
    internal var castVolume: Float = 1f

    internal val pairingGate = PairingGate()

    /**
     * The live control channel, for sending back up it.
     *
     * The handshake reads and writes this channel from one coroutine, which is why it was never a
     * field before. A remote press is the first thing that originates on *this* end at an arbitrary
     * moment, so it needs a way in - [ControlChannel.send] is synchronised for the same reason.
     * Volatile because the UI thread reads it while the session coroutine writes it.
     */
    @Volatile
    internal var channel: ControlChannel? = null

    /**
     * Do what the remote asked, wherever the player for it happens to be.
     *
     * **A served session applies the press here**, because that is where the player is: the phone
     * paused its own before the cast started, so a round trip to it would move nothing and take a
     * LAN's latency doing it. The phone finds out from the next snapshot, half a second later at
     * worst. Screen mirroring is the other way round - the phone's player is the one making the
     * sound - so the command goes to it, unchanged.
     *
     * [PlaybackAction.Next] and [PlaybackAction.Previous] always go to the phone, whichever kind of
     * session it is: the queue is a list only the phone can see. Dropped silently with no session,
     * which is the honest answer - the remote was pressed at a screen with nothing playing on it.
     */
    fun send(command: PlaybackCommand) {
        val served = contentPlayer
        // On the main thread already, which is where ExoPlayer must be touched: every caller is
        // `MirrorActivity`'s key handling.
        if (served != null && served.apply(command)) {
            // A press has to be visible before the reporter's next tick, or the overlay lags the
            // sound coming out of this very box.
            onPlaybackState(served.snapshot())
            return
        }
        val live = channel ?: return
        scope.launch {
            live.sendSafely(command, command.action.toString())
        }
    }

    /** Skip forward or back by whichever interval the end holding the player uses. */
    fun skip(forward: Boolean) {
        send(PlaybackCommand(if (forward) PlaybackAction.SkipForward else PlaybackAction.SkipBack))
    }

    /**
     * Nudge the shared volume level up or down by one step.
     *
     * The level is read from the last snapshot rather than held separately, so there is one answer to
     * "how loud is it" however the session is arranged. [send] then puts the new level wherever the
     * player is: on this box's own player for a served session, or on the phone for screen mirroring,
     * where the phone owns the level, stores it, and keeps it for local playback afterwards.
     *
     * Returns false with no session, so the key falls through to the box's own volume control.
     */
    fun nudgeVolume(up: Boolean): Boolean {
        val current = mutableState.value.playback?.state?.volume?.takeIf { it.isFinite() } ?: return false
        val level = (current + if (up) VOLUME_STEP else -VOLUME_STEP).coerceIn(0f, 1f)
        send(PlaybackCommand(PlaybackAction.SetVolume, value = level.toDouble()))
        return true
    }

    fun start(context: Context) {
        val appContext = context.applicationContext
        synchronized(lifecycleLock) {
            if (acceptJob?.isActive == true) return
            acceptJob = scope.launch { listen(appContext) }
        }
    }

    fun stop() {
        synchronized(lifecycleLock) {
            // Close the sockets first: accept(), control read, and UDP receive are blocking
            // calls that coroutine cancellation cannot interrupt, and closing unblocks them
            // immediately without blocking the caller (often the main thread in ReceiverService).
            runCatching { channel?.close() }
                .onFailure { Log.debug(TAG, "could not close control channel on stop", it) }
            channel = null
            runCatching { serverSocket?.close() }
                .onFailure { Log.debug(TAG, "could not close server socket on stop", it) }
            serverSocket = null
            runCatching { mediaSocket?.close() }
                .onFailure { Log.debug(TAG, "could not close media socket on stop", it) }
            mediaSocket = null
            acceptJob?.cancel()
            acceptJob = null
            sessionJob?.cancel()
            sessionJob = null
            val media = mediaJob
            mediaJob = null
            if (media != null) {
                media.cancel()
                drainingMediaJob = media
            }
            frameWidth = 0
            frameHeight = 0
            advertiser?.unadvertise()
            advertiser = null
        }
        forgetPlayback()
        mutableState.update { it.copy(phase = ReceiverPhase.Starting) }
    }

    /**
     * Drop everything the last session said about playback.
     *
     * Both halves together, always: clearing [ReceiverUiState.playback] is what takes the overlay away,
     * and resetting [castVolume] is what stops the *next* session inheriting this one's gain. Missing
     * the second is a quiet, nasty failure - a screen-mirroring session that follows a quiet cast would
     * play at that gain for ever, with no snapshot to change it and `nudgeVolume` declining to try.
     *
     * The metadata goes with them, and has to: it is not merely stale but wrong, and a cover left on
     * screen over the next session's audio would look deliberate.
     */
    internal fun forgetPlayback() {
        castVolume = 1f
        mutableState.update {
            it.copy(
                playback = null,
                nowPlaying = null,
                playingResourceId = "",
                artwork = null,
            )
        }
    }

    /** Called by `MirrorActivity` once its `SurfaceView` has a surface to draw into. */
    fun attachSurface(newSurface: Surface) {
        surface = newSurface
        // A served session hands the surface straight to its player. Nothing is being decoded here,
        // so there is no media loop to notice one appearing.
        contentPlayer?.setSurface(newSurface)
    }

    /**
     * The surface is going away - rotation, or the Activity finishing.
     *
     * Only the reference is cleared here. The media loop owns the decoder and releases it when it
     * next sees that there is nowhere to draw, so nothing is ever released underneath a `MediaCodec`
     * call in flight.
     */
    fun detachSurface() {
        // Taken off the player first: handing a released surface to ExoPlayer is what breaks the
        // *next* session rather than this one.
        contentPlayer?.setSurface(null)
        surface = null
    }

    // ---- accepting ----

    private suspend fun listen(context: Context) {
        val store = PairingStore(context)
        val identity = PqcIdentity.loadOrCreate(store, prefix = "castTv")
        val deviceId = store.deviceId()
        val name = store.friendlyName(fallback = defaultName())
        // Audio is advertised alongside video for the first time. It never needed negotiating while
        // every session had a picture - a TV with no Opus decoder simply played silence - but an
        // audio-only session stands or falls on it, and the phone can only refuse by name if it was
        // told.
        val limits = VideoDecoder.limits().copy(audioCodecs = AudioPlayer.limits())

        val server = try {
            ServerSocket(0)
        } catch (e: IOException) {
            Log.error(TAG, "could not bind a control socket", e)
            mutableState.update { it.copy(phase = ReceiverPhase.Failed(ReceiverFailure.Handshake)) }
            return
        } catch (e: SecurityException) {
            Log.error(TAG, "could not bind a control socket", e)
            mutableState.update { it.copy(phase = ReceiverPhase.Failed(ReceiverFailure.Handshake)) }
            return
        }
        serverSocket = server
        try {
            val nsd = ReceiverAdvertiser(context) {
                mutableState.update { state ->
                    state.copy(
                        localNetworkBlocked = advertiser?.localNetworkBlocked == true,
                        networkLabel = NetworkLabel.of(context),
                    )
                }
            }
            advertiser = nsd
            nsd.advertise(friendlyName = name, deviceId = deviceId, port = server.localPort, limits = limits)
            mutableState.value = ReceiverUiState(
                phase = ReceiverPhase.Advertising,
                deviceName = name,
                localNetworkBlocked = nsd.localNetworkBlocked,
                networkLabel = NetworkLabel.of(context),
            )
            Log.status(TAG, "receiving as '$name' ($deviceId) on control port ${server.localPort}")

            acceptLoop(server, context, store, identity, deviceId, name, limits, nsd)
        } finally {
            runCatching { server.close() }
                .onFailure { Log.debug(TAG, "could not close server socket in listen cleanup", it) }
            if (serverSocket === server) serverSocket = null
        }
    }

    /**
     * Accept phones one at a time for as long as this receiver runs.
     *
     * Extracted from [listen] so that function stays within the method-length budget; everything
     * about one connection still lives in [launchSession].
     */
    private suspend fun acceptLoop(
        server: ServerSocket,
        context: Context,
        store: PairingStore,
        identity: PqcIdentity,
        deviceId: String,
        name: String,
        limits: DecoderLimits,
        nsd: ReceiverAdvertiser,
    ) {
        while (currentCoroutineContext().isActive) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                if (currentCoroutineContext().isActive) Log.status(TAG, "accept failed", e)
                return
            } catch (e: SecurityException) {
                if (currentCoroutineContext().isActive) Log.status(TAG, "accept failed", e)
                return
            }
            if (sessionJob?.isActive == true) {
                // One screen, one session. Refusing is what stops anyone on the LAN from displacing a
                // running mirror without authenticating at all.
                Log.status(TAG, "refusing ${socket.inetAddress} - already receiving")
                runCatching { socket.close() }
                    .onFailure { Log.debug(TAG, "could not close refused peer socket", it) }
                continue
            }
            launchSession(socket, context, store, identity, deviceId, name, limits, nsd)
        }
    }

    /**
     * Hand one accepted socket to a session coroutine.
     *
     * A failure from the previous session has been on screen long enough; the phone connecting
     * now is what the user cares about. The previous session's playback goes with it, or the
     * next phone would inherit a seek bar describing something that is no longer playing.
     */
    private fun launchSession(
        socket: java.net.Socket,
        context: Context,
        store: PairingStore,
        identity: PqcIdentity,
        deviceId: String,
        name: String,
        limits: DecoderLimits,
        nsd: ReceiverAdvertiser,
    ) {
        val channel = ControlChannel(socket)
        forgetPlayback()
        mutableState.update {
            if (it.phase is ReceiverPhase.Failed) {
                it.copy(phase = ReceiverPhase.Advertising)
            } else {
                it
            }
        }
        this@ReceiverController.channel = channel
        sessionJob = scope.launch {
            try {
                runSession(context, channel, store, identity, deviceId, name, limits)
            } catch (e: IOException) {
                Log.status(TAG, "session ended", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "session ended", e)
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "session ended", e)
            } finally {
                channel.close()
                if (this@ReceiverController.channel === channel) {
                    this@ReceiverController.channel = null
                }
                endMediaSuspending()
                forgetPlayback()
                // A failure the user has to read is *not* overwritten with "ready" - it stays until
                // the next phone tries, which is when it stops being the useful thing to show.
                // Check the session coroutine's own liveness (not scope.isActive, which stop()
                // never cancels) so stop() setting ReceiverPhase.Starting is not overwritten back
                // to Advertising when this finally finishes asynchronously.
                if (currentCoroutineContext().isActive && acceptJob?.isActive == true) {
                    mutableState.update {
                        if (it.phase is ReceiverPhase.Failed) {
                            it
                        } else {
                            it.copy(
                                phase = ReceiverPhase.Advertising,
                                localNetworkBlocked = nsd.localNetworkBlocked,
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- one session ----

    /**
     * Everything agreed before either kind of session starts: the greeting, our identity, the
     * sealed secret and the pairing proof.
     *
     * Null when the phone went away or offered something unusable, which ends the session the
     * same way in every case - so the callers share one early return instead of five.
     */
    private suspend fun handshake(
        context: Context,
        channel: ControlChannel,
        store: PairingStore,
        identity: PqcIdentity,
        deviceId: String,
        deviceName: String,
        limits: DecoderLimits,
    ): Handshake? {
        val transcript = Transcript()

        val greeting = receiveGreeting(channel, transcript) ?: return null
        if (greeting.version != PROTOCOL_VERSION) {
            Log.status(TAG, "refusing protocol version ${greeting.version}, we speak $PROTOCOL_VERSION")
            mutableState.update { it.copy(phase = ReceiverPhase.Failed(ReceiverFailure.Handshake)) }
            return null
        }
        if (greeting.senderId.isBlank() || greeting.senderId.length > MAX_SENDER_ID_LENGTH) {
            Log.status(TAG, "refusing greeting with invalid senderId")
            mutableState.update { it.copy(phase = ReceiverPhase.Failed(ReceiverFailure.Handshake)) }
            return null
        }
        val safeGreeting = greeting.copy(
            senderName = sanitizePeerLabel(greeting.senderName).ifBlank { channel.remoteAddress },
        )
        Log.status(TAG, "'${safeGreeting.senderName}' connected from ${channel.remoteAddress}")

        transcript.add(
            channel.send(
                TvIdentity(
                    receiverName = deviceName,
                    receiverId = deviceId,
                    publicBundle = ProtocolBase64.encode(identity.publicBundle),
                    limits = limits,
                    displayModes = PanelModes.of(context),
                ),
            ),
        )

        val secret = openSealedSecret(channel, transcript, identity) ?: return null
        val keys = SessionKeys.of(secret)
        // From here on the control channel is AES-256-GCM. Both ends install the cipher at exactly
        // this point, which is what keeps them in step without a per-frame flag an attacker could
        // clear.
        channel.codec.useSessionKey(keys.control)

        if (!authenticate(channel, store, keys, transcript.value(), safeGreeting)) return null
        mutableState.update { it.copy(phase = ReceiverPhase.Connected(safeGreeting.senderName)) }
        return Handshake(keys = keys, senderName = safeGreeting.senderName)
    }

    /** The phone's greeting, with its wire bytes added to the pairing transcript. */
    private suspend fun receiveGreeting(
        channel: ControlChannel,
        transcript: Transcript,
    ): Hello? {
        val hello = channel.receive() ?: return null
        val greeting = hello.message as? Hello ?: return null
        transcript.add(hello.body)
        return greeting
    }

    /**
     * The session secret, unsealed with our identity.
     *
     * Null when the phone sealed to a bundle that is not ours - a stale one from before a reset,
     * or an attacker's. Either way there is no shared secret and nothing to do but close, so the
     * failure is put on screen here and the caller just ends the session.
     */
    private suspend fun openSealedSecret(
        channel: ControlChannel,
        transcript: Transcript,
        identity: PqcIdentity,
    ): ByteArray? {
        val sealed = channel.receive() ?: return null
        val sealedSecret = sealed.message as? SealedSecret ?: return null
        transcript.add(sealed.body)
        val secret = ProtocolBase64.decode(sealedSecret.sealed)
            ?.let { SecretSealing.open(identity, it) }
        if (secret != null) return secret
        Log.status(TAG, "could not open the sealed secret; the phone has a stale identity for us")
        mutableState.update { it.copy(phase = ReceiverPhase.Failed(ReceiverFailure.Handshake)) }
        return null
    }

    /** What a completed handshake agrees: the session keys and who is on the other end. */
    private data class Handshake(val keys: SessionKeys, val senderName: String)

    private suspend fun runSession(
        context: Context,
        channel: ControlChannel,
        store: PairingStore,
        identity: PqcIdentity,
        deviceId: String,
        deviceName: String,
        limits: DecoderLimits,
    ) {
        val agreed = handshake(context, channel, store, identity, deviceId, deviceName, limits)
            ?: return
        configurationLoop(context, channel, agreed.keys, agreed.senderName)
    }

    /**
     * **A loop rather than one configuration, because a content session gives the channel back.**
     * Ending a cast is far more common than disconnecting a television, and the pairing is exactly
     * what the user just spent time on - so `CONTENT_ENDED` returns here and the next cast starts
     * without re-picking the TV. Screen mirroring never comes back: its session lives in the UDP
     * loop until the socket dies.
     */
    private suspend fun configurationLoop(
        context: Context,
        channel: ControlChannel,
        keys: SessionKeys,
        senderName: String,
    ) {
        while (true) {
            val configured = channel.receive() ?: return
            // The fork between the two kinds of session. Screen mirroring has no file behind it and
            // keeps the RTP path; anything with a file is served over HTTPS and decoded here, which is
            // why seeking becomes an offset and a pause is nobody's business but this end's.
            when (val first = configured.message) {
                is StreamConfig -> {
                    startStreaming(channel, keys, first, senderName)
                    mirrorSession(channel, keys, first, senderName)
                    return
                }
                is ContentSession -> {
                    if (!serveContent(context, channel, first, senderName)) return
                    mutableState.update { it.copy(phase = ReceiverPhase.Connected(senderName)) }
                    forgetPlayback()
                }
                is Bye -> {
                    Log.status(TAG, "'$senderName' said goodbye")
                    return
                }
                // Echoed rather than treated as a surprise, so a keep-alive cannot end the very channel
                // it exists to preserve. A snapshot, a command or a metadata update still in flight
                // from the session that just ended is dropped for the same reason: there is no longer
                // a player for the first two, and nothing on screen for the third. Metadata is the
                // likeliest of the three to land here, because the phone prepares it off the path that
                // ends the session - a cover read and re-compressed while the user closed the cast.
                is Ping -> channel.sendSafely(Ping, "ping echo")
                is PlaybackState, is PlaybackCommand, is NowPlaying -> Unit
                else -> return
            }
        }
    }

    /**
     * The rest of a screen-mirroring session: everything that arrives while the UDP loop runs.
     *
     * The session now lives in that loop; this coroutine stays here so a BYE or a dropped socket tears
     * everything down through the same path. It is also where the codec configuration arrives, which
     * for AV1 is what the media loop is waiting on before it can start a decoder at all - it is
     * repeated on every key-frame request, so this handles it more than once. And it is where playback
     * snapshots arrive, twice a second, for as long as an app is casting encoded content - as does the
     * metadata that says what that content *is*, which an encoded video needs quite as much as a
     * served track did.
     */
    private suspend fun mirrorSession(
        channel: ControlChannel,
        keys: SessionKeys,
        config: StreamConfig,
        senderName: String,
    ) {
        // The session's *current* configuration, which is no longer fixed for its lifetime: the
        // phone re-negotiates when the user picks a different resolution or refresh rate.
        var current = config
        while (true) {
            val next = channel.receive() ?: break
            when (val message = next.message) {
                is Bye -> {
                    Log.status(TAG, "'$senderName' said goodbye")
                    return
                }
                // **A second STREAM_CONFIG re-arms the session rather than being ignored.**
                // Silently dropping it here - which `else` used to do - left the phone waiting
                // for a STREAM_READY that never came while it had already stopped sending, so a
                // resolution change showed up as the picture freezing on its last frame. The old
                // decoder and socket go first: they are sized and bound for the geometry being
                // replaced.
                is StreamConfig -> {
                    Log.status(
                        TAG,
                        "'$senderName' is switching to ${message.width}x${message.height} " +
                            "@ ${message.frameRate}fps",
                    )
                    endMediaSuspending()
                    startStreaming(channel, keys, message, senderName)
                    current = message
                }
                is VideoCodecConfig -> onVideoCodecConfig(message, current)
                is PlaybackState -> onPlaybackState(message)
                // What the encoded picture is of. Names no resource - nothing is being served here -
                // so the gate in `ReceiverUiState.nowPlayingForCurrentItem` passes it straight
                // through: this end holds no player, so the phone's latest word is the only word.
                is NowPlaying -> mutableState.update { it.copy(nowPlaying = message) }
                // As in the content-session loop below: echoed so the phone's read deadline moves
                // too. Screen mirroring never sends one, so this only fires for app content.
                is Ping -> channel.sendSafely(Ping, "ping echo")
                else -> Unit
            }
        }
    }

    /**
     * Take a playback snapshot, and stamp it with the moment it became true.
     *
     * The timestamp is taken here rather than in the UI because this is the closest thing to "when it
     * was so" that exists - anything later would fold recomposition delay into the seek bar's anchor.
     *
     * Fed from the phone for screen mirroring and from this box's own player for a served session,
     * which is the whole of the direction change: the overlay is drawn from whichever end owns the
     * clock, through one field either way.
     *
     * Not logged. Two of these a second would drown the once-a-second throughput line that everything
     * else about a session is diagnosed from.
     */
    internal fun onPlaybackState(message: PlaybackState) {
        val safeVolume = if (message.volume.isFinite()) message.volume.coerceIn(0f, 1f) else castVolume
        castVolume = safeVolume
        val sanitized = if (safeVolume == message.volume) message else message.copy(volume = safeVolume)
        mutableState.update {
            it.copy(
                playback = PlaybackSnapshot(
                    state = sanitized,
                    receivedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Take the codec configuration the phone sent, and say enough about it to diagnose it from a log.
     *
     * **The length and the leading bytes are the whole point of this log line.** Whether AV1's
     * `BUFFER_FLAG_CODEC_CONFIG` is an `av1C` configuration record or a bare sequence-header OBU is a
     * device fact, not an API one, and it decides whether `csd-0` was the right place to put it - so it
     * has to be readable from the one hardware session where it can be answered. `0x81` leads an `av1C`
     * record (marker 1, version 1); `0x0a` leads a sequence header OBU with a size field.
     */
    internal fun onVideoCodecConfig(message: VideoCodecConfig, config: StreamConfig) {
        val codec = config.videoCodec
        if (codec == null) {
            // An audio-only session has no decoder to configure. Ignored rather than treated as a
            // fault: it means the phone sent one anyway, which is harmless and says nothing useful.
            Log.status(TAG, "a codec config arrived for a session with no video")
            return
        }
        val csd = ProtocolBase64.decode(message.csd)
        if (csd == null || csd.isEmpty() || csd.size > MAX_CODEC_CONFIG_BYTES) {
            Log.status(TAG, "the phone sent an invalid codec config (${csd?.size ?: 0} bytes)")
            return
        }
        val shape = when (csd.first()) {
            0x81.toByte() -> "an av1C configuration record"
            0x0a.toByte() -> "a sequence header OBU"
            else -> "an unrecognised form"
        }
        Log.status(
            TAG,
            "codec config for ${codec.label}: ${csd.size} bytes, $shape, " +
                "[${csd.take(CSD_LOG_BYTES).joinToString(" ") { "%02x".format(it) }}]; " +
                "the stream is ${config.width}x${config.height}",
        )
        videoCodecConfig = csd
    }

    /**
     * Whether the phone has told us it is deliberately not producing frames.
     *
     * The one thing that distinguishes "paused" from "broken", and the pipeline had no way to know it
     * until the phone started reporting playback: a paused sender and a dead link look identical from
     * here - no frames arriving - and every recovery mechanism is built for the second. False for screen
     * mirroring, which never reports playback and can never be paused, so its behaviour is unchanged.
     */
    internal fun senderIdle(): Boolean =
        mutableState.value.playback?.state?.let { !it.playing && !it.buffering } == true

    /**
     * Stop the media loop and await its resource release without blocking a caller thread.
     *
     * The media job is **joined** under [NonCancellable], not just cancelled: it holds a `MediaCodec`
     * and an `AudioTrack`, and a second session starting while the first is still inside a call on
     * either would release one out from under the other. Closing [mediaSocket] first unblocks any
     * `DatagramSocket.receive` immediately.
     *
     * Deliberately does **not** touch `sessionJob`. That field is written only by [listen], which is
     * the one coroutine that decides whether a connection is accepted; a session's own `finally`
     * clearing it could otherwise land *after* [listen] had stored the next session's job, leaving the
     * field null and letting a third phone in alongside a running one.
     */
    internal suspend fun endMediaSuspending() {
        val jobs = synchronized(lifecycleLock) {
            runCatching { mediaSocket?.close() }
                .onFailure { Log.debug(TAG, "could not close media socket in endMedia", it) }
            mediaSocket = null
            val current = mediaJob
            mediaJob = null
            val draining = drainingMediaJob
            drainingMediaJob = null
            listOfNotNull(current, draining)
        }
        withContext(NonCancellable) {
            for (job in jobs) {
                job.cancelAndJoin()
            }
        }
        frameWidth = 0
        frameHeight = 0
    }

    /** Leading bytes of `csd-0` in the codec-config log line: enough to name its shape. */
    private const val CSD_LOG_BYTES = 16

    /** What the TV calls itself, before the user renames it. */
    private fun defaultName(): String =
        listOf(Build.MODEL, Build.DEVICE)
            .firstOrNull { !it.isNullOrBlank() }
            ?: "MA Cast TV"
}
