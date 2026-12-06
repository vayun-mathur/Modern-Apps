package com.vayunmathur.watch.service

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.WearMediaControlsProtocol
import com.vayunmathur.library.wearlink.mediacontrols.capMediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MediaControlsState())
    val state: StateFlow<MediaControlsState> = _state.asStateFlow()

    @Volatile private var node: WearLinkClientNode? = null

    @Volatile private var observingLink = false

    @Volatile private var appContext: Context? = null
    private var controllers: List<MediaController> = emptyList()
    private var generation = 0L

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
        observeLink(client)
        runCatching {
            manager()?.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent())
        }
        refresh()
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
        scope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) refresh()
                wasConnected = connected
            }
        }
    }

    fun refresh() {
        val context = appContext ?: return
        val granted = isListenerGranted(context)
        var snapshots = emptyList<MediaSessionSnapshot>()
        if (granted) {
            runCatching { manager()?.getActiveSessions(listenerComponent()) }.getOrNull()?.let { found ->
                controllers.forEach { runCatching { it.unregisterCallback(callback) } }
                controllers = found.take(WearMediaControlsProtocol.MAX_SESSIONS)
                controllers.forEach { runCatching { it.registerCallback(callback) } }
                snapshots = controllers.map { it.snapshot() }
            }
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val next =
            MediaControlsState(
                sessions = snapshots,
                activeSessionId = snapshots.firstOrNull { it.isPlaying }?.id ?: snapshots.firstOrNull()?.id ?: "",
                listenerGranted = granted,
                volume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0,
                maxVolume = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0,
                generation = ++generation,
            )
        _state.value = next
        scope.launch {
            runCatching {
                node?.putData(
                    WearMediaControlsProtocol.STATE_PATH,
                    WearMediaControlsProtocol.json.encodeToString(next).encodeToByteArray(),
                )
            }
        }
    }

    fun applyOp(op: MediaControlOp) {
        val context = appContext ?: return
        val audio = context.getSystemService(AudioManager::class.java)
        when (op.kind) {
            MediaOpKind.SET_VOLUME ->
                audio?.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    op.volume.coerceIn(0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)),
                    0,
                )
            MediaOpKind.ADJUST_VOLUME ->
                repeat(kotlin.math.abs(op.volumeDelta).coerceAtMost(5)) {
                    audio?.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        if (op.volumeDelta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                        0,
                    )
                }
            else -> {
                val controller =
                    controllers.firstOrNull { op.sessionId.isEmpty() || it.sessionId() == op.sessionId }
                        ?: controllers.firstOrNull { it.snapshot().isPlaying } ?: controllers.firstOrNull() ?: return
                val controls = controller.transportControls
                when (op.kind) {
                    MediaOpKind.PLAY -> controls.play()
                    MediaOpKind.PAUSE -> controls.pause()
                    MediaOpKind.PLAY_PAUSE ->
                        if (controller.playbackState?.state ==
                            PlaybackState.STATE_PLAYING
                        ) {
                            controls.pause()
                        } else {
                            controls.play()
                        }
                    MediaOpKind.SKIP_NEXT -> controls.skipToNext()
                    MediaOpKind.SKIP_PREVIOUS -> controls.skipToPrevious()
                    MediaOpKind.SEEK_TO -> controls.seekTo(op.positionMs.coerceAtLeast(0L))
                    MediaOpKind.SEEK_BY ->
                        controls.seekTo(
                            ((controller.playbackState?.position ?: 0L) + op.deltaMs).coerceAtLeast(0L),
                        )
                    MediaOpKind.SELECT_SESSION -> Unit
                    else -> Unit
                }
            }
        }
        refresh()
    }

    private fun MediaController.sessionId(): String = sessionToken.toString()

    private fun MediaController.snapshot(): MediaSessionSnapshot {
        val meta = metadata
        val pb = playbackState
        val actions = pb?.actions ?: 0L
        return capMediaSession(
            MediaSessionSnapshot(
                id = sessionId(),
                appLabel =
                    runCatching {
                        val pm = appContext!!.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                    }.getOrDefault(packageName),
                packageName = packageName,
                title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                artist =
                    meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
                album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
                isPlaying = pb?.state == PlaybackState.STATE_PLAYING || pb?.state == PlaybackState.STATE_BUFFERING,
                positionMs = pb?.position ?: 0L,
                durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                canPlay = actions and PlaybackState.ACTION_PLAY != 0L,
                canPause = actions and PlaybackState.ACTION_PAUSE != 0L,
                canSkipNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
                canSkipPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            ),
        )
    }

    private fun manager(): MediaSessionManager? = appContext?.getSystemService(MediaSessionManager::class.java)

    private fun listenerComponent() = ComponentName(appContext!!, MediaNotificationListenerService::class.java)

    fun isListenerGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.contains(context.packageName)
    }
}
