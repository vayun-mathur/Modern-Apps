package com.vayunmathur.watch.service

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.WearMediaControlsProtocol
import com.vayunmathur.library.wearlink.mediacontrols.capMediaSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicLong

internal const val PLAYBACK_POSITION_UNKNOWN_MS = -1L
internal const val MAX_ADJUST_VOLUME_STEPS = 5

/**
 * Computes the live extrapolated playback position at [elapsedRealtimeMs].
 *
 * When [basePositionMs] is unknown (`PLAYBACK_POSITION_UNKNOWN`), returns 0.
 * When actively playing with a valid [lastPositionUpdateTimeMs], advances by
 * `(elapsedRealtimeMs - lastPositionUpdateTimeMs) * playbackSpeed`. Clamps to
 * `0..durationMs` when [durationMs] > 0, else to `>= 0`.
 */
internal fun extrapolatePlaybackPosition(
    basePositionMs: Long,
    isPlaying: Boolean,
    lastPositionUpdateTimeMs: Long,
    playbackSpeed: Float,
    elapsedRealtimeMs: Long,
    durationMs: Long,
    positionUnknownSentinel: Long = PLAYBACK_POSITION_UNKNOWN_MS,
): Long {
    if (basePositionMs == positionUnknownSentinel) return 0L
    val raw =
        if (isPlaying && lastPositionUpdateTimeMs > 0L) {
            val elapsedMs = (elapsedRealtimeMs - lastPositionUpdateTimeMs).coerceAtLeast(0L)
            basePositionMs + (elapsedMs * playbackSpeed).toLong()
        } else {
            basePositionMs
        }
    return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
}

/** Clamped target position for a relative `SEEK_BY` op. */
internal fun computeSeekByTarget(
    currentPositionMs: Long,
    deltaMs: Long,
    durationMs: Long,
): Long {
    val raw = currentPositionMs + deltaMs
    return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
}

/** Resolves the published active session id, honoring [selectedSessionId] while present. */
internal fun resolveActiveSessionId(
    sessions: List<MediaSessionSnapshot>,
    selectedSessionId: String?,
): String {
    if (!selectedSessionId.isNullOrEmpty() && sessions.any { it.id == selectedSessionId }) {
        return selectedSessionId
    }
    return sessions.firstOrNull { it.isPlaying }?.id ?: sessions.firstOrNull()?.id ?: ""
}

/** Resolves which session id an op targets: explicit id, user-selected id, playing, or first. */
internal fun selectTargetSessionId(
    sessions: List<MediaSessionSnapshot>,
    requestedSessionId: String,
    selectedSessionId: String?,
): String? {
    if (requestedSessionId.isNotEmpty()) {
        sessions.firstOrNull { it.id == requestedSessionId }?.let { return it.id }
    }
    if (!selectedSessionId.isNullOrEmpty()) {
        sessions.firstOrNull { it.id == selectedSessionId }?.let { return it.id }
    }
    return sessions.firstOrNull { it.isPlaying }?.id ?: sessions.firstOrNull()?.id
}

/** True when a [PlaybackState] state represents active playback (playing or buffering). */
internal fun isActivePlaybackState(state: Int?): Boolean =
    state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

/** Returns the clamped stream volume for `SET_VOLUME`, or null when [requestedVolume] is negative. */
internal fun resolveSetVolume(
    requestedVolume: Int,
    maxVolume: Int,
): Int? = if (requestedVolume < 0) null else requestedVolume.coerceIn(0, maxVolume.coerceAtLeast(0))

/** True when [actions] includes play capability (either explicit `ACTION_PLAY` or `ACTION_PLAY_PAUSE`). */
internal fun supportsPlay(actions: Long): Boolean =
    actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L

/** True when [actions] includes pause capability (either explicit `ACTION_PAUSE` or `ACTION_PLAY_PAUSE`). */
internal fun supportsPause(actions: Long): Boolean =
    actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE) != 0L

/** Bounded signed step count in `-5..5` for `ADJUST_VOLUME`, safe even for `Int.MIN_VALUE`. */
internal fun clampAdjustVolumeSteps(volumeDelta: Int): Int =
    volumeDelta.coerceIn(-MAX_ADJUST_VOLUME_STEPS, MAX_ADJUST_VOLUME_STEPS)

/**
 * Phone media-session bridge: snapshots active [MediaController]s and
 * publishes them over the conduit (appId `mediacontrols`); applies ops
 * arriving from the watch on the real controllers / [AudioManager].
 *
 * Session enumeration needs our [MediaNotificationListenerService] to
 * be user-granted: without the grant `getActiveSessions` throws, the
 * state publishes `listenerGranted = false` and the UI offers the
 * system grant trampoline. No privileged permission is used.
 *
 * Started by the phone `ConduitService` (the conduit host this bridge
 * is a client of), by `MainActivity` and by the listener's connect
 * callback, and republishes its snapshot on every conduit connect.
 */
object MediaSessionBridge {
    private const val TAG = "MediaSessionBridge"
    private val lifecycleLock = Any()
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private val _state = MutableStateFlow(MediaControlsState())
    val state: StateFlow<MediaControlsState> = _state.asStateFlow()

    @Volatile private var publishChannel = Channel<MediaControlsState>(Channel.CONFLATED)

    @Volatile private var artworkChannel = Channel<ByteArray>(Channel.CONFLATED)

    @Volatile private var node: WearLinkClientNode? = null

    @Volatile private var appContext: Context? = null

    private var stateScope: CoroutineScope? = null
    private var ioScope: CoroutineScope? = null
    private var publisherJob: Job? = null
    private var artworkPublisherJob: Job? = null
    private var linkObserverJob: Job? = null

    private var controllers: List<MediaController> = emptyList()
    private var selectedSessionId: String? = null
    private var sessionsListenerRegistered = false
    private val artworkDeduplicator = ArtworkPublishDeduplicator()
    private var cachedArtwork: CachedActiveArtwork? = null
    private var artworkDirty = true

    private data class TrackArtworkSignature(
        val title: String,
        val artist: String,
        val album: String,
        val artUri: String?,
        val hasInlineBitmap: Boolean,
    )

    private data class CachedActiveArtwork(
        val sessionId: String,
        val signature: TrackArtworkSignature,
        val extracted: ExtractedArtwork?,
    )

    private val listener =
        object : WearLinkListener {
            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearMediaControlsProtocol.OP_PATH) return
                runCatching {
                    applyOp(WearMediaControlsProtocol.json.decodeFromString<MediaControlOp>(body.decodeToString()))
                }.onFailure { err ->
                    Log.status(TAG, "ignoring invalid media op: ${err::class.simpleName}")
                }
            }
        }

    private val callback =
        object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()

            override fun onMetadataChanged(metadata: MediaMetadata?) = refresh(artworkChanged = true)

            override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = refresh()

            override fun onSessionDestroyed() = refresh(artworkChanged = true)
        }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { refresh(artworkChanged = true) }

    fun start(context: Context) {
        val ctx = context.applicationContext
        val client =
            synchronized(lifecycleLock) {
                appContext = ctx
                if (stateScope?.isActive != true) {
                    stateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
                }
                val activeIoScope =
                    ioScope?.takeIf { it.isActive }
                        ?: CoroutineScope(SupervisorJob() + Dispatchers.IO).also {
                            ioScope = it
                        }
                val activeNode =
                    node ?: WearLinkClientNode(
                        ctx,
                        WearMediaControlsProtocol.APP_ID,
                        listener,
                    ).also { node = it }
                ensurePublisherStartedLocked(activeIoScope, publishChannel, artworkChannel)
                observeLinkLocked(activeIoScope, activeNode)
                activeNode
            }
        // WearLinkClientNode.start() is a no-op while bound and retries
        // a bind that failed (Watch app absent, service unavailable), so
        // every bridge start re-offers it: keeping a dead first-attempt
        // node forever left mediacontrols unregistered until process
        // death, and the conduit host drops sends from unregistered
        // clients.
        client.start()
        refresh(artworkChanged = true)
    }

    /** Release bridge coroutines, conduit binding, and media session listeners. */
    fun stop() {
        val oldNode: WearLinkClientNode?
        val oldStateScope: CoroutineScope?
        val oldIoScope: CoroutineScope?
        val oldChannel: Channel<MediaControlsState>
        val oldArtworkChannel: Channel<ByteArray>
        val oldContext: Context?
        synchronized(lifecycleLock) {
            oldNode = node
            node = null
            oldStateScope = stateScope
            stateScope = null
            oldIoScope = ioScope
            ioScope = null
            publisherJob?.cancel()
            publisherJob = null
            artworkPublisherJob?.cancel()
            artworkPublisherJob = null
            linkObserverJob?.cancel()
            linkObserverJob = null
            oldChannel = publishChannel
            publishChannel = Channel(Channel.CONFLATED)
            oldArtworkChannel = artworkChannel
            artworkChannel = Channel(Channel.CONFLATED)
            oldContext = appContext
        }
        oldChannel.close()
        oldArtworkChannel.close()
        oldIoScope?.cancel()
        oldStateScope?.cancel()
        oldNode?.stop()
        synchronized(stateLock) {
            cachedArtwork = null
            artworkDirty = true
            artworkDeduplicator.reset()
            if (oldContext != null) {
                clearControllersLocked(oldContext)
            }
        }
    }

    private fun ensurePublisherStartedLocked(
        activeIoScope: CoroutineScope,
        channel: Channel<MediaControlsState>,
        artChannel: Channel<ByteArray>,
    ) {
        if (publisherJob?.isActive != true) {
            publisherJob =
                activeIoScope.launch {
                    for (snapshot in channel) {
                        try {
                            node?.putData(
                                WearMediaControlsProtocol.STATE_PATH,
                                WearMediaControlsProtocol.json.encodeToString(snapshot).encodeToByteArray(),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (expected: Exception) {
                            Log.status(TAG, "media state publish failed: ${expected.message}")
                        }
                    }
                }
        }
        if (artworkPublisherJob?.isActive != true) {
            artworkPublisherJob =
                activeIoScope.launch {
                    for (artworkBytes in artChannel) {
                        try {
                            val delivered =
                                node?.putData(
                                    WearMediaControlsProtocol.ARTWORK_PATH,
                                    artworkBytes,
                                ) == true
                            if (!delivered) {
                                synchronized(stateLock) { artworkDeduplicator.reset() }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (expected: Exception) {
                            synchronized(stateLock) { artworkDeduplicator.reset() }
                            Log.status(TAG, "media artwork publish failed: ${expected.message}")
                        }
                    }
                }
        }
    }

    /**
     * Republish on every conduit (re)connect. The first publish from
     * [start] races both the local Messenger bind (no conduit yet, the
     * send is refused) and the RFCOMM link (the host caches the item
     * locally but does not resend its cache to the peer on connect), so
     * without this the watch kept the empty default state — no sessions,
     * grant prompt forever — until a media session happened to change.
     * Every other conduit publisher republishes on Connected the same
     * way.
     */
    private fun observeLinkLocked(
        activeIoScope: CoroutineScope,
        client: WearLinkClientNode,
    ) {
        if (linkObserverJob?.isActive == true) return
        linkObserverJob =
            activeIoScope.launch {
                var wasConnected = false
                client.state.collect { linkState ->
                    val connected = linkState is WearLinkState.Connected
                    if (connected && !wasConnected) {
                        refresh(artworkChanged = true, forceArtworkRepublish = true)
                    }
                    wasConnected = connected
                }
            }
    }

    fun refresh(
        artworkChanged: Boolean = false,
        forceArtworkRepublish: Boolean = false,
    ) {
        val activeStateScope = synchronized(lifecycleLock) { stateScope } ?: return
        activeStateScope.launch {
            synchronized(stateLock) {
                if (artworkChanged) artworkDirty = true
                refreshLocked(forceArtworkRepublish = forceArtworkRepublish)
            }
        }
    }

    fun applyOp(op: MediaControlOp) {
        val activeStateScope = synchronized(lifecycleLock) { stateScope } ?: return
        activeStateScope.launch {
            synchronized(stateLock) {
                applyOpLocked(op)
            }
        }
    }

    private fun clearControllersLocked(context: Context) {
        controllers.forEach { runCatching { it.unregisterCallback(callback) } }
        controllers = emptyList()
        selectedSessionId = null
        runCatching {
            manager(context)?.removeOnActiveSessionsChangedListener(sessionsListener)
        }
        sessionsListenerRegistered = false
    }

    private fun refreshLocked(forceArtworkRepublish: Boolean = false) {
        val context = appContext ?: return
        val granted = isListenerGranted(context)
        var effectiveGranted = granted
        var snapshots = emptyList<MediaSessionSnapshot>()
        if (granted) {
            val found =
                runCatching {
                    manager(context)?.getActiveSessions(listenerComponent(context))
                }.onFailure { err ->
                    Log.debug(TAG, "getActiveSessions failed: ${err::class.simpleName}")
                }.getOrNull()
            if (found != null) {
                if (!sessionsListenerRegistered) {
                    runCatching {
                        manager(context)?.addOnActiveSessionsChangedListener(
                            sessionsListener,
                            listenerComponent(context),
                            mainHandler,
                        )
                        sessionsListenerRegistered = true
                    }.onFailure { err ->
                        Log.status(TAG, "active sessions listener registration failed: ${err::class.simpleName}")
                    }
                }
                controllers.forEach { runCatching { it.unregisterCallback(callback) } }
                controllers = found.take(WearMediaControlsProtocol.MAX_SESSIONS)
                controllers.forEach { controller ->
                    runCatching { controller.registerCallback(callback, mainHandler) }
                        .onFailure { err ->
                            Log.debug(TAG, "controller callback registration failed: ${err::class.simpleName}")
                        }
                }
                snapshots = controllers.map { it.snapshot(context) }
            } else {
                clearControllersLocked(context)
                effectiveGranted = false
            }
        } else {
            clearControllersLocked(context)
        }
        if (selectedSessionId != null && snapshots.none { it.id == selectedSessionId }) {
            selectedSessionId = null
        }
        val activeSessionId = resolveActiveSessionId(snapshots, selectedSessionId)
        val activeArtwork = resolveActiveArtworkLocked(context, activeSessionId)
        val activeHash = activeArtwork?.artworkHash.orEmpty()
        val snapshotsWithArtwork =
            if (activeHash.isEmpty()) {
                snapshots
            } else {
                snapshots.map { snap ->
                    if (snap.id == activeSessionId) snap.copy(artworkHash = activeHash) else snap
                }
            }
        val audio = context.getSystemService(AudioManager::class.java)
        val next =
            MediaControlsState(
                sessions = snapshotsWithArtwork,
                activeSessionId = activeSessionId,
                listenerGranted = effectiveGranted,
                volume = runCatching { audio?.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0,
                maxVolume = runCatching { audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0,
                generation = generation.incrementAndGet(),
            )
        _state.value = next
        publishChannel.trySend(next)
        if (artworkDeduplicator.shouldPublish(activeSessionId, activeHash, forceRepublish = forceArtworkRepublish)) {
            artworkChannel.trySend(activeArtwork?.wireBytes ?: ByteArray(0))
        }
    }

    private fun resolveActiveArtworkLocked(
        context: Context,
        activeSessionId: String,
    ): ExtractedArtwork? {
        if (activeSessionId.isEmpty()) {
            cachedArtwork = null
            artworkDirty = false
            return null
        }
        val controller = controllers.firstOrNull { it.sessionId() == activeSessionId }
        val meta = controller?.let { runCatching { it.metadata }.getOrNull() }
        if (meta == null) {
            cachedArtwork = null
            artworkDirty = false
            return null
        }
        val signature =
            TrackArtworkSignature(
                title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                artist =
                    meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
                album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
                artUri = extractArtworkUriString(meta),
                hasInlineBitmap = extractInlineArtworkBitmap(meta) != null,
            )
        val cached = cachedArtwork
        if (!artworkDirty && cached != null && cached.sessionId == activeSessionId && cached.signature == signature) {
            return cached.extracted
        }
        val extracted = extractActiveArtwork(context, activeSessionId, meta)
        cachedArtwork = CachedActiveArtwork(activeSessionId, signature, extracted)
        artworkDirty = false
        return extracted
    }

    private fun applyOpLocked(op: MediaControlOp) {
        val context = appContext ?: return
        when (op.kind) {
            MediaOpKind.SET_VOLUME,
            MediaOpKind.ADJUST_VOLUME,
            -> applyVolumeOpLocked(context.getSystemService(AudioManager::class.java), op)
            else -> {
                if (!isListenerGranted(context)) {
                    clearControllersLocked(context)
                    refreshLocked()
                    return
                }
                if (op.kind == MediaOpKind.SELECT_SESSION) {
                    if (op.sessionId.isNotEmpty() && controllers.any { it.sessionId() == op.sessionId }) {
                        selectedSessionId = op.sessionId
                        artworkDirty = true
                    }
                    refreshLocked()
                    return
                }
                val controller = resolveControllerLocked(op.sessionId) ?: return
                applyTransportOpLocked(controller, op)
            }
        }
        refreshLocked()
    }

    private fun applyVolumeOpLocked(
        audio: AudioManager?,
        op: MediaControlOp,
    ) {
        when (op.kind) {
            MediaOpKind.SET_VOLUME -> {
                val maxVolume = runCatching { audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0
                val targetVolume = resolveSetVolume(op.volume, maxVolume) ?: return
                runCatching { audio?.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0) }
                    .onFailure { Log.status(TAG, "setStreamVolume failed: ${it.message}") }
            }
            MediaOpKind.ADJUST_VOLUME -> {
                val steps = clampAdjustVolumeSteps(op.volumeDelta)
                val direction = if (steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                repeat(kotlin.math.abs(steps)) {
                    runCatching { audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
                        .onFailure { Log.status(TAG, "adjustStreamVolume failed: ${it.message}") }
                }
            }
            else -> Unit
        }
    }

    private fun applyTransportOpLocked(
        controller: MediaController,
        op: MediaControlOp,
    ) {
        runCatching {
            val controls = controller.transportControls
            when (op.kind) {
                MediaOpKind.PLAY -> controls.play()
                MediaOpKind.PAUSE -> controls.pause()
                MediaOpKind.PLAY_PAUSE ->
                    if (isActivePlaybackState(controller.playbackState?.state)) {
                        controls.pause()
                    } else {
                        controls.play()
                    }
                MediaOpKind.SKIP_NEXT -> controls.skipToNext()
                MediaOpKind.SKIP_PREVIOUS -> controls.skipToPrevious()
                MediaOpKind.SEEK_TO -> controls.seekTo(op.positionMs.coerceAtLeast(0L))
                MediaOpKind.SEEK_BY -> {
                    val durationMs =
                        (controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                            .coerceAtLeast(0L)
                    val currentPositionMs = livePositionMs(controller.playbackState, durationMs)
                    controls.seekTo(computeSeekByTarget(currentPositionMs, op.deltaMs, durationMs))
                }
                else -> Unit
            }
        }.onFailure { Log.status(TAG, "media transport op ${op.kind} failed: ${it.message}") }
    }

    private fun resolveControllerLocked(requestedSessionId: String): MediaController? {
        if (requestedSessionId.isNotEmpty()) {
            controllers.firstOrNull { it.sessionId() == requestedSessionId }?.let { return it }
        }
        val selected = selectedSessionId
        if (!selected.isNullOrEmpty()) {
            controllers.firstOrNull { it.sessionId() == selected }?.let { return it }
        }
        return controllers.firstOrNull { isActivePlaybackState(it.playbackState?.state) }
            ?: controllers.firstOrNull()
    }

    private fun livePositionMs(
        pb: PlaybackState?,
        durationMs: Long,
    ): Long {
        if (pb == null) return 0L
        return extrapolatePlaybackPosition(
            basePositionMs = pb.position,
            isPlaying = pb.state == PlaybackState.STATE_PLAYING,
            lastPositionUpdateTimeMs = pb.lastPositionUpdateTime,
            playbackSpeed = pb.playbackSpeed,
            elapsedRealtimeMs = SystemClock.elapsedRealtime(),
            durationMs = durationMs,
            positionUnknownSentinel = PlaybackState.PLAYBACK_POSITION_UNKNOWN,
        )
    }

    private fun MediaController.sessionId(): String = sessionToken.toString()

    private fun MediaController.snapshot(context: Context): MediaSessionSnapshot {
        val meta = runCatching { metadata }.getOrNull()
        val pb = runCatching { playbackState }.getOrNull()
        val actions = pb?.actions ?: 0L
        val durationMs = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        return capMediaSession(
            MediaSessionSnapshot(
                id = sessionId(),
                appLabel =
                    runCatching {
                        val pm = context.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                    }.getOrDefault(packageName),
                packageName = packageName,
                title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                artist =
                    meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
                album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
                isPlaying = isActivePlaybackState(pb?.state),
                positionMs = livePositionMs(pb, durationMs),
                durationMs = durationMs,
                canPlay = supportsPlay(actions),
                canPause = supportsPause(actions),
                canSkipNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
                canSkipPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            ),
        )
    }

    private fun manager(context: Context): MediaSessionManager? =
        context.getSystemService(MediaSessionManager::class.java)

    private fun listenerComponent(context: Context) =
        ComponentName(context, MediaNotificationListenerService::class.java)

    fun isListenerGranted(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching {
            manager.isNotificationListenerAccessGranted(listenerComponent(context))
        }.getOrDefault(false)
    }
}
