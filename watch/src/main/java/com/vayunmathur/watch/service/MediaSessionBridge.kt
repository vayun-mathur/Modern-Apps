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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicLong

internal const val PLAYBACK_POSITION_UNKNOWN_MS = -1L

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
internal fun clampAdjustVolumeSteps(volumeDelta: Int): Int = volumeDelta.coerceIn(-5, 5)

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
    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val publishChannel = Channel<MediaControlsState>(Channel.CONFLATED)
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private val _state = MutableStateFlow(MediaControlsState())
    val state: StateFlow<MediaControlsState> = _state.asStateFlow()

    @Volatile private var node: WearLinkClientNode? = null

    @Volatile private var observingLink = false

    @Volatile private var publisherStarted = false

    @Volatile private var appContext: Context? = null

    private var controllers: List<MediaController> = emptyList()
    private var selectedSessionId: String? = null
    private var sessionsListenerRegistered = false

    private val listener =
        object : WearLinkListener {
            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearMediaControlsProtocol.OP_PATH) return
                runCatching {
                    applyOp(WearMediaControlsProtocol.json.decodeFromString<MediaControlOp>(body.decodeToString()))
                }
            }
        }

    private val callback =
        object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()

            override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()

            override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = refresh()

            override fun onSessionDestroyed() = refresh()
        }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { refresh() }

    fun start(context: Context) {
        appContext = context.applicationContext
        val client =
            synchronized(this) {
                node ?: WearLinkClientNode(
                    context.applicationContext,
                    WearMediaControlsProtocol.APP_ID,
                    listener,
                ).also { node = it }
            }
        // WearLinkClientNode.start() is a no-op while bound and retries
        // a bind that failed (Watch app absent, service unavailable), so
        // every bridge start re-offers it: keeping a dead first-attempt
        // node forever left mediacontrols unregistered until process
        // death, and the conduit host drops sends from unregistered
        // clients.
        client.start()
        ensurePublisherStarted()
        observeLink(client)
        refresh()
    }

    private fun ensurePublisherStarted() {
        synchronized(this) {
            if (publisherStarted) return
            publisherStarted = true
        }
        ioScope.launch {
            for (snapshot in publishChannel) {
                try {
                    node?.putData(
                        WearMediaControlsProtocol.STATE_PATH,
                        WearMediaControlsProtocol.json.encodeToString(snapshot).encodeToByteArray(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "media state publish failed: ${e.message}")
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
    private fun observeLink(client: WearLinkClientNode) {
        synchronized(this) {
            if (observingLink) return
            observingLink = true
        }
        ioScope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) refresh()
                wasConnected = connected
            }
        }
    }

    fun refresh() {
        stateScope.launch {
            synchronized(stateLock) {
                refreshLocked()
            }
        }
    }

    fun applyOp(op: MediaControlOp) {
        stateScope.launch {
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

    private fun refreshLocked() {
        val context = appContext ?: return
        val granted = isListenerGranted(context)
        var effectiveGranted = granted
        var snapshots = emptyList<MediaSessionSnapshot>()
        if (granted) {
            val found =
                runCatching {
                    manager(context)?.getActiveSessions(listenerComponent(context))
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
                    }
                }
                controllers.forEach { runCatching { it.unregisterCallback(callback) } }
                controllers = found.take(WearMediaControlsProtocol.MAX_SESSIONS)
                controllers.forEach { runCatching { it.registerCallback(callback, mainHandler) } }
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
        val audio = context.getSystemService(AudioManager::class.java)
        val next =
            MediaControlsState(
                sessions = snapshots,
                activeSessionId = resolveActiveSessionId(snapshots, selectedSessionId),
                listenerGranted = effectiveGranted,
                volume = runCatching { audio?.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0,
                maxVolume = runCatching { audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0,
                generation = generation.incrementAndGet(),
            )
        _state.value = next
        publishChannel.trySend(next)
    }

    private fun applyOpLocked(op: MediaControlOp) {
        val context = appContext ?: return
        val audio = context.getSystemService(AudioManager::class.java)
        when (op.kind) {
            MediaOpKind.SET_VOLUME -> {
                val maxVolume = runCatching { audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0
                val targetVolume = resolveSetVolume(op.volume, maxVolume)
                if (targetVolume != null) {
                    runCatching { audio?.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0) }
                        .onFailure { Log.status(TAG, "setStreamVolume failed: ${it.message}") }
                }
            }
            MediaOpKind.ADJUST_VOLUME -> {
                val steps = clampAdjustVolumeSteps(op.volumeDelta)
                val direction = if (steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                repeat(kotlin.math.abs(steps)) {
                    runCatching { audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
                        .onFailure { Log.status(TAG, "adjustStreamVolume failed: ${it.message}") }
                }
            }
            else -> {
                if (!isListenerGranted(context)) {
                    clearControllersLocked(context)
                    refreshLocked()
                    return
                }
                if (op.kind == MediaOpKind.SELECT_SESSION) {
                    if (op.sessionId.isNotEmpty() && controllers.any { it.sessionId() == op.sessionId }) {
                        selectedSessionId = op.sessionId
                    }
                    refreshLocked()
                    return
                }
                val controller = resolveControllerLocked(op.sessionId) ?: return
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
        }
        refreshLocked()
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
