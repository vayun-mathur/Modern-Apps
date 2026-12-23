package com.vayunmathur.auto.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.vayunmathur.auto.notifications.MessageMirrorService
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream
import android.media.MediaMetadata as PlatformMediaMetadata
import android.media.session.MediaController as PlatformMediaController

/**
 * Watches the on-device media session and publishes snapshots.
 *
 * Binds a Media3 [MediaController] to MA Music's `PlaybackService` (or, if that
 * is not installed, the first declared `MediaBrowserService`) and forwards every
 * metadata / playback-state change as a [NowPlayingInfo] snapshot, falling back
 * to `currentMediaItem?.mediaMetadata` whenever `mediaMetadata` is empty. When
 * the Media3 controller is absent or idle and notification-listener access is
 * active, reads active/paused sessions via [MediaSessionManager.getActiveSessions]
 * as a read-only fallback so tracks show reliably on the dashboard media card.
 *
 * All session work hops to the main thread; [onUpdate] may be invoked from any
 * thread, so sinks must be thread-safe (a `StateFlow` set, a main-posted view
 * update) rather than doing work inline.
 */
class MediaPlaybackMonitor(
    private val context: Context,
    private val onUpdate: (NowPlayingInfo) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listenerComponent = ComponentName(context, MessageMirrorService::class.java)
    private var controller: MediaController? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var sessionManager: MediaSessionManager? = null
    private var activeSessionsRegistered = false
    private var platformController: PlatformMediaController? = null
    private var cachedArtworkKey: Triple<String, String?, String?>? = null
    private var cachedArtworkBytes: ByteArray? = null

    @Volatile private var stopped = false

    private val listener =
        object : Player.Listener {
            override fun onMediaMetadataChanged(metadata: MediaMetadata) = publish()

            override fun onIsPlayingChanged(isPlaying: Boolean) = publish()

            override fun onPlaybackStateChanged(playbackState: Int) = publish()

            override fun onTimelineChanged(
                timeline: Timeline,
                reason: Int,
            ) = publish()

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) = publish()
        }

    private val controllerListener =
        object : MediaController.Listener {
            override fun onDisconnected(disconnected: MediaController) {
                if (controller === disconnected) {
                    disconnected.removeListener(listener)
                    controller = null
                    publish()
                }
            }
        }

    private val platformCallback =
        object : PlatformMediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = publish()

            override fun onMetadataChanged(metadata: PlatformMediaMetadata?) = publish()

            override fun onSessionDestroyed() {
                detachPlatformController()
                refreshPlatformSessions()
                publish()
            }
        }

    private val activeSessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            if (stopped) return@OnActiveSessionsChangedListener
            updatePlatformSessions(controllers.orEmpty())
            publish()
        }

    /**
     * Binds to the media session and starts the read-only active-session
     * fallback. Safe from any thread; binding hops to the main thread because
     * session binding is a lifecycle operation.
     */
    fun start() {
        stopped = false
        mainHandler.post {
            if (stopped) return@post
            startActiveSessionFallback()
            if (controller != null || controllerFuture != null) return@post
            val component =
                resolveMediaSession() ?: run {
                    Log.status(TAG, "no media browser service; now-playing uses active-session fallback only")
                    return@post
                }
            val future =
                MediaController
                    .Builder(context, SessionToken(context, component))
                    .setListener(controllerListener)
                    .buildAsync()
            controllerFuture = future
            future.addListener(
                {
                    val connected = runCatching { future.get() }.getOrNull()
                    mainHandler.post { onConnected(future, connected) }
                },
                { it.run() },
            )
        }
    }

    /** Toggles phone playback from the car card's tap target. Safe from any thread. */
    fun toggle() {
        mainHandler.post {
            val active = controller ?: return@post
            if (active.isPlaying) {
                active.pause()
            } else {
                if (active.playbackState == Player.STATE_IDLE && active.mediaItemCount > 0) {
                    active.prepare()
                }
                active.play()
            }
        }
    }

    /**
     * Skips to the previous queue item from the car card's prev button.
     * Mirrors [toggle]: posted to main, no-op with no controller. Safe from
     * any thread.
     */
    fun seekToPrevious() {
        mainHandler.post {
            val active = controller ?: return@post
            if (active.hasPreviousMediaItem()) active.seekToPrevious()
        }
    }

    /**
     * Skips to the next queue item from the car card's next button.
     * Mirrors [toggle]: posted to main, no-op with no controller. Safe from
     * any thread.
     */
    fun seekToNext() {
        mainHandler.post {
            val active = controller ?: return@post
            if (active.hasNextMediaItem()) active.seekToNext()
        }
    }

    /** Drops the controller and active-session fallback. Safe from any thread. */
    fun stop() {
        stopped = true
        mainHandler.post {
            controllerFuture?.let { future ->
                runCatching { MediaController.releaseFuture(future) }
            }
            controllerFuture = null
            controller?.removeListener(listener)
            runCatching { controller?.release() }
            controller = null
            stopActiveSessionFallback()
        }
    }

    private fun startActiveSessionFallback() {
        if (activeSessionsRegistered) return
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return
        sessionManager = manager
        runCatching {
            manager.addOnActiveSessionsChangedListener(activeSessionsListener, listenerComponent, mainHandler)
            activeSessionsRegistered = true
            updatePlatformSessions(manager.getActiveSessions(listenerComponent))
            if (platformController != null) publish()
        }.onFailure { err ->
            Log.dev(TAG, "active-session fallback unavailable: ${err.message}")
        }
    }

    private fun stopActiveSessionFallback() {
        if (activeSessionsRegistered) {
            runCatching { sessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener) }
            activeSessionsRegistered = false
        }
        detachPlatformController()
        sessionManager = null
        cachedArtworkKey = null
        cachedArtworkBytes = null
    }

    private fun refreshPlatformSessions() {
        val manager = sessionManager ?: context.getSystemService(MediaSessionManager::class.java) ?: return
        sessionManager = manager
        runCatching {
            if (!activeSessionsRegistered) {
                manager.addOnActiveSessionsChangedListener(activeSessionsListener, listenerComponent, mainHandler)
                activeSessionsRegistered = true
            }
            updatePlatformSessions(manager.getActiveSessions(listenerComponent))
        }
    }

    private fun updatePlatformSessions(controllers: List<PlatformMediaController>) {
        val best = selectBestPlatformController(controllers)
        if (best?.sessionToken == platformController?.sessionToken) return
        detachPlatformController()
        if (best != null) {
            runCatching { best.registerCallback(platformCallback, mainHandler) }
                .onSuccess { platformController = best }
        }
    }

    private fun detachPlatformController() {
        platformController?.let { current ->
            runCatching { current.unregisterCallback(platformCallback) }
        }
        platformController = null
    }

    private fun selectBestPlatformController(controllers: List<PlatformMediaController>): PlatformMediaController? {
        if (controllers.isEmpty()) return null
        val playing = controllers.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (playing.isNotEmpty()) {
            return playing.firstOrNull { it.packageName == MUSIC_PACKAGE } ?: playing.first()
        }
        val showable = controllers.filter { hasShowablePlatformMetadata(it.metadata) }
        if (showable.isNotEmpty()) {
            return showable.firstOrNull { it.packageName == MUSIC_PACKAGE } ?: showable.first()
        }
        return null
    }

    private fun onConnected(
        future: com.google.common.util.concurrent.ListenableFuture<MediaController>,
        connected: MediaController?,
    ) {
        if (controllerFuture === future) controllerFuture = null
        if (connected == null) {
            Log.status(TAG, "media controller connect failed; falling back to active sessions")
            refreshPlatformSessions()
            publish()
            return
        }
        if (stopped || controller != null) {
            runCatching { connected.release() }
            return
        }
        connected.addListener(listener)
        controller = connected
        publish()
    }

    private fun publish() {
        val media3Info = controller?.let { snapshotFromMedia3(it) }
        if (platformController == null && media3Info?.shouldShowCard() != true) {
            refreshPlatformSessions()
        }
        val platformInfo = platformController?.let { snapshotFromPlatform(it) }
        val chosen = selectPreferredNowPlaying(media3Info, platformInfo) ?: return
        onUpdate(chosen)
    }

    private fun snapshotFromMedia3(active: MediaController): NowPlayingInfo {
        val sourceIcon =
            runCatching {
                val token = active.connectedToken ?: return@runCatching null
                context.packageManager.getApplicationIcon(token.packageName)
            }.getOrNull()
        return extractMedia3NowPlaying(
            playerMetadata = active.mediaMetadata,
            itemMetadata = active.currentMediaItem?.mediaMetadata,
            isPlaying = active.isPlaying,
            positionMs = active.currentPosition,
            durationMs = active.duration,
            hasPrevious = active.hasPreviousMediaItem(),
            hasNext = active.hasNextMediaItem(),
            sourceIcon = sourceIcon,
        )
    }

    private fun snapshotFromPlatform(active: PlatformMediaController): NowPlayingInfo {
        val meta = active.metadata
        val title =
            firstNonBlank(
                meta?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                meta?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE),
            )
        val artist =
            firstNonBlank(
                meta?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST),
                meta?.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                meta?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            )
        val artworkKey = Triple(active.packageName, title, artist)
        val artworkBytes =
            if (artworkKey == cachedArtworkKey) {
                cachedArtworkBytes
            } else {
                val encoded = encodePlatformArtwork(meta)
                cachedArtworkKey = artworkKey
                cachedArtworkBytes = encoded
                encoded
            }
        val sourceIcon =
            runCatching {
                context.packageManager.getApplicationIcon(active.packageName)
            }.getOrNull()
        return extractPlatformNowPlaying(
            metadata = meta,
            state = active.playbackState,
            artworkData = artworkBytes,
            sourceIcon = sourceIcon,
        )
    }

    private fun encodePlatformArtwork(metadata: PlatformMediaMetadata?): ByteArray? {
        val bitmap =
            metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ART)
                ?: return null
        return runCatching {
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, ARTWORK_JPEG_QUALITY, out)
                out.toByteArray()
            }
        }.getOrNull()
    }

    /**
     * Resolves the session to watch, preferring MA Music.
     *
     * The class name is a string on purpose: the auto module must not take a
     * compile dependency on the music app module, and the manifest already
     * queries this exact package plus the generic browse action, so both
     * lookups below stay visible to PackageManager.
     */
    private fun resolveMediaSession(): ComponentName? {
        val pm = context.packageManager
        val direct = ComponentName(MUSIC_PACKAGE, MUSIC_SERVICE_CLASS)
        if (runCatching { pm.getServiceInfo(direct, 0) }.isSuccess) return direct
        // Fallback: anything declaring a browsable media surface.
        val browse = Intent("android.media.browse.MediaBrowserService")
        val info = pm.queryIntentServices(browse, 0).firstOrNull()?.serviceInfo ?: return null
        return ComponentName(info.packageName, info.name)
    }

    internal companion object {
        const val TAG = "MaAuto.Media"
        const val MUSIC_PACKAGE = "com.vayunmathur.music"
        const val MUSIC_SERVICE_CLASS = "com.vayunmathur.music.service.PlaybackService"
        private const val ARTWORK_JPEG_QUALITY = 85

        internal fun extractMedia3NowPlaying(
            playerMetadata: MediaMetadata,
            itemMetadata: MediaMetadata?,
            isPlaying: Boolean,
            positionMs: Long,
            durationMs: Long,
            hasPrevious: Boolean,
            hasNext: Boolean,
            sourceIcon: Drawable? = null,
        ): NowPlayingInfo =
            NowPlayingInfo(
                title =
                    firstNonBlank(
                        playerMetadata.title,
                        itemMetadata?.title,
                        playerMetadata.displayTitle,
                        itemMetadata?.displayTitle,
                    ),
                artist =
                    firstNonBlank(
                        playerMetadata.artist,
                        itemMetadata?.artist,
                        playerMetadata.albumArtist,
                        itemMetadata?.albumArtist,
                        playerMetadata.subtitle,
                        itemMetadata?.subtitle,
                    ),
                playing = isPlaying,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.takeIf { it >= 0L },
                artworkData = playerMetadata.artworkData ?: itemMetadata?.artworkData,
                displayIcon = sourceIcon,
                hasPrevious = hasPrevious,
                hasNext = hasNext,
            )

        internal fun extractPlatformNowPlaying(
            metadata: PlatformMediaMetadata?,
            state: PlaybackState?,
            artworkData: ByteArray? = null,
            sourceIcon: Drawable? = null,
        ): NowPlayingInfo {
            val actions = state?.actions ?: 0L
            return NowPlayingInfo(
                title =
                    firstNonBlank(
                        metadata?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                        metadata?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE),
                    ),
                artist =
                    firstNonBlank(
                        metadata?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST),
                        metadata?.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                        metadata?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                    ),
                playing = state?.state == PlaybackState.STATE_PLAYING,
                positionMs = (state?.position ?: 0L).coerceAtLeast(0L),
                durationMs = metadata?.getLong(PlatformMediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0L },
                artworkData = artworkData,
                displayIcon = sourceIcon,
                hasPrevious = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
                hasNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
            )
        }

        internal fun selectPreferredNowPlaying(
            media3: NowPlayingInfo?,
            platform: NowPlayingInfo?,
        ): NowPlayingInfo? =
            when {
                media3 != null && media3.playing -> media3
                platform != null && platform.playing -> platform
                media3 != null && media3.shouldShowCard() -> media3
                platform != null && platform.shouldShowCard() -> platform
                else -> media3 ?: platform
            }

        private fun hasShowablePlatformMetadata(metadata: PlatformMediaMetadata?): Boolean =
            firstNonBlank(
                metadata?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                metadata?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE),
            ) != null

        private fun firstNonBlank(vararg values: CharSequence?): String? =
            values.firstNotNullOfOrNull { it?.toString()?.takeIf(String::isNotBlank) }
    }
}
