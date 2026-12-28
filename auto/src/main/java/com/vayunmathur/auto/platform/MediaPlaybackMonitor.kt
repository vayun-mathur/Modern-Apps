package com.vayunmathur.auto.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
 * Universally watches active on-device media sessions across ALL installed
 * media apps and publishes [NowPlayingInfo] snapshots + transport controls.
 *
 * Uses [MediaSessionManager.getActiveSessions] — directly with a `null`
 * listener component when privileged `MEDIA_CONTENT_CONTROL` is granted on
 * MAOS (no Notification Access required), or via [MessageMirrorService] on
 * stock Android when notification access is granted — to follow whichever app
 * is playing (Spotify, TIDAL, YouTube, YouTube Music, Pocket Casts, Audible,
 * MA Music, etc.). Also maintains a Media3 [MediaController] bound to the
 * selected or first available `MediaLibraryService` / `MediaBrowserService` so
 * transport controls work even without active-session access. Switching apps
 * via [bindToApp] hands the dashboard media card and transport buttons to that
 * app.
 */
class MediaPlaybackMonitor(
    private val context: Context,
    private val onUpdate: (NowPlayingInfo) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listenerComponent = ComponentName(context, MessageMirrorService::class.java)
    private var controller: MediaController? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var boundComponent: ComponentName? = null
    private var preferredPackage: String? = null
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

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = publish()

            override fun onRepeatModeChanged(repeatMode: Int) = publish()
        }

    private val controllerListener =
        object : MediaController.Listener {
            override fun onDisconnected(disconnected: MediaController) {
                if (controller === disconnected) {
                    disconnected.removeListener(listener)
                    controller = null
                    boundComponent = null
                    publish()
                }
            }
        }

    private val platformCallback =
        object : PlatformMediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = publish()

            override fun onMetadataChanged(metadata: PlatformMediaMetadata?) = publish()

            override fun onQueueChanged(queue: MutableList<android.media.session.MediaSession.QueueItem>?) = publish()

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
     * Starts observing all active platform media sessions and binds a Media3
     * [MediaController] to the first available media service as a companion path.
     */
    fun start() {
        stopped = false
        mainHandler.post {
            if (stopped) return@post
            startActiveSessionMonitor()
            if (controller != null || controllerFuture != null) return@post
            val component =
                resolveMediaSession() ?: run {
                    Log.status(TAG, "no media browser service; now-playing uses active-session monitor only")
                    return@post
                }
            connectMedia3(component)
        }
    }

    /**
     * Focuses monitoring and fallback Media3 binding on [component] (e.g. when
     * the user selects TIDAL, Spotify, YouTube, or MA Music in the car launcher).
     */
    fun bindToApp(component: ComponentName) {
        mainHandler.post {
            if (stopped) return@post
            preferredPackage = component.packageName
            refreshPlatformSessions()
            if (boundComponent != component) {
                releaseMedia3Controller()
                connectMedia3(component)
            } else {
                publish()
            }
        }
    }

    /** Toggles playback on whichever session (platform or Media3) is currently active. */
    fun toggle() {
        mainHandler.post {
            val target = resolveActiveTransportTarget()
            if (target == TransportTarget.PLATFORM) {
                val pc = platformController ?: return@post
                val playing = pc.playbackState?.state == PlaybackState.STATE_PLAYING
                runCatching {
                    if (playing) pc.transportControls.pause() else pc.transportControls.play()
                }
            } else {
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
    }

    /** Skips to the previous track on whichever session is currently active. */
    fun seekToPrevious() {
        mainHandler.post {
            if (resolveActiveTransportTarget() == TransportTarget.PLATFORM) {
                runCatching { platformController?.transportControls?.skipToPrevious() }
            } else {
                val active = controller ?: return@post
                if (active.hasPreviousMediaItem()) active.seekToPrevious()
            }
        }
    }

    /** Skips to the next track on whichever session is currently active. */
    fun seekToNext() {
        mainHandler.post {
            if (resolveActiveTransportTarget() == TransportTarget.PLATFORM) {
                runCatching { platformController?.transportControls?.skipToNext() }
            } else {
                val active = controller ?: return@post
                if (active.hasNextMediaItem()) active.seekToNext()
            }
        }
    }

    /** Seeks to [positionMs] on whichever session is currently active. */
    fun seekTo(positionMs: Long) {
        mainHandler.post {
            val clamped = positionMs.coerceAtLeast(0L)
            if (resolveActiveTransportTarget() == TransportTarget.PLATFORM) {
                runCatching { platformController?.transportControls?.seekTo(clamped) }
            } else {
                controller?.seekTo(clamped)
            }
        }
    }

    /** Sends a custom playback action (Like, Shuffle, Repeat, etc.) to whichever session is active. */
    fun sendCustomAction(actionId: String) {
        mainHandler.post {
            if (resolveActiveTransportTarget() == TransportTarget.PLATFORM) {
                runCatching { platformController?.transportControls?.sendCustomAction(actionId, null) }
            } else {
                controller?.let { CarMediaMetadataExtras.dispatchMedia3CustomAction(it, actionId) }
            }
        }
    }

    /** Jumps playback to queue [index] on whichever session is currently active. */
    fun playQueueIndex(index: Int) {
        mainHandler.post {
            if (resolveActiveTransportTarget() == TransportTarget.PLATFORM) {
                val pc = platformController ?: return@post
                val item = runCatching { pc.queue?.getOrNull(index) }.getOrNull() ?: return@post
                runCatching { pc.transportControls.skipToQueueItem(item.queueId) }
            } else {
                val active = controller ?: return@post
                runCatching {
                    if (index in 0 until active.mediaItemCount) {
                        active.seekToDefaultPosition(index)
                        active.play()
                    }
                }
            }
        }
    }

    /** Drops both the Media3 controller and platform active-session listener. */
    fun stop() {
        stopped = true
        mainHandler.post {
            releaseMedia3Controller()
            stopActiveSessionMonitor()
            preferredPackage = null
        }
    }

    private enum class TransportTarget { MEDIA3, PLATFORM }

    private fun resolveActiveTransportTarget(): TransportTarget {
        val m3 = controller
        val pc = platformController
        if (pc == null) return TransportTarget.MEDIA3
        if (m3 == null) return TransportTarget.PLATFORM
        val pcPlaying = pc.playbackState?.state == PlaybackState.STATE_PLAYING
        return when {
            pcPlaying && !m3.isPlaying -> TransportTarget.PLATFORM
            m3.isPlaying -> TransportTarget.MEDIA3
            hasShowablePlatformMetadata(pc.metadata) && !snapshotFromMedia3(m3).shouldShowCard() ->
                TransportTarget.PLATFORM
            preferredPackage != null && pc.packageName == preferredPackage -> TransportTarget.PLATFORM
            else -> TransportTarget.MEDIA3
        }
    }

    private fun connectMedia3(component: ComponentName) {
        boundComponent = component
        val future =
            MediaController
                .Builder(context, SessionToken(context, component))
                .setListener(controllerListener)
                .buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val connected = runCatching { future.get() }.getOrNull()
                mainHandler.post { onConnected(future, component, connected) }
            },
            { it.run() },
        )
    }

    private fun releaseMedia3Controller() {
        controllerFuture?.let { future -> runCatching { MediaController.releaseFuture(future) } }
        controllerFuture = null
        controller?.removeListener(listener)
        runCatching { controller?.release() }
        controller = null
        boundComponent = null
    }

    /**
     * Returns `null` when privileged `MEDIA_CONTENT_CONTROL` is granted on MAOS
     * (direct active-session access without Notification Access), or
     * [MessageMirrorService] otherwise.
     */
    internal fun activeSessionListenerComponent(): ComponentName? =
        resolveActiveSessionListenerComponent(context, listenerComponent)

    private fun startActiveSessionMonitor() {
        if (activeSessionsRegistered) return
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return
        sessionManager = manager
        val listenerComp = activeSessionListenerComponent()
        runCatching {
            manager.addOnActiveSessionsChangedListener(activeSessionsListener, listenerComp, mainHandler)
            activeSessionsRegistered = true
            updatePlatformSessions(manager.getActiveSessions(listenerComp))
            if (platformController != null) publish()
        }.onFailure { err ->
            Log.dev(TAG, "active-session monitor unavailable: ${err.message}")
        }
    }

    private fun stopActiveSessionMonitor() {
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
        val listenerComp = activeSessionListenerComponent()
        runCatching {
            if (!activeSessionsRegistered) {
                manager.addOnActiveSessionsChangedListener(activeSessionsListener, listenerComp, mainHandler)
                activeSessionsRegistered = true
            }
            updatePlatformSessions(manager.getActiveSessions(listenerComp))
        }
    }

    private fun updatePlatformSessions(controllers: List<PlatformMediaController>) {
        val best = selectBestPlatformController(controllers, preferredPackage)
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

    private fun onConnected(
        future: com.google.common.util.concurrent.ListenableFuture<MediaController>,
        component: ComponentName,
        connected: MediaController?,
    ) {
        if (controllerFuture === future) controllerFuture = null
        if (connected == null) {
            Log.status(TAG, "media controller connect failed for $component; using active sessions")
            if (boundComponent == component) boundComponent = null
            refreshPlatformSessions()
            publish()
            return
        }
        if (stopped || boundComponent != component || controller != null) {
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
        val chosen = selectPreferredNowPlaying(media3Info, platformInfo, preferredPackage) ?: return
        onUpdate(chosen)
    }

    private fun snapshotFromMedia3(active: MediaController): NowPlayingInfo {
        val pkg = active.connectedToken?.packageName ?: boundComponent?.packageName
        val sourceIcon =
            pkg?.let { packageName ->
                runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
            }
        val appLabel = pkg?.let { resolveAppLabel(it) }
        val customActions = CarMediaMetadataExtras.extractMedia3CustomActions(active)
        val (queue, activeQueueIndex) = CarMediaMetadataExtras.extractMedia3Queue(active)
        return extractMedia3NowPlaying(
            playerMetadata = active.mediaMetadata,
            itemMetadata = active.currentMediaItem?.mediaMetadata,
            isPlaying = active.isPlaying,
            positionMs = active.currentPosition,
            durationMs = active.duration,
            hasPrevious = active.hasPreviousMediaItem(),
            hasNext = active.hasNextMediaItem(),
            sourceIcon = sourceIcon,
            packageName = pkg,
            customActions = customActions,
            queue = queue,
            activeQueueIndex = activeQueueIndex,
            appLabel = appLabel,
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
        val appLabel = resolveAppLabel(active.packageName)
        val state = active.playbackState
        val customActions = CarMediaMetadataExtras.extractPlatformCustomActions(state)
        val (queue, activeQueueIndex) =
            CarMediaMetadataExtras.extractPlatformQueue(
                queue = runCatching { active.queue }.getOrNull(),
                activeQueueId = state?.activeQueueItemId ?: -1L,
            )
        return extractPlatformNowPlaying(
            metadata = meta,
            state = state,
            artworkData = artworkBytes,
            sourceIcon = sourceIcon,
            packageName = active.packageName,
            customActions = customActions,
            queue = queue,
            activeQueueIndex = activeQueueIndex,
            appLabel = appLabel,
        )
    }

    private fun resolveAppLabel(packageName: String): String? =
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().takeIf(String::isNotBlank)
        }.getOrNull()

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

    /** Resolves any installed Media3 `MediaLibraryService` or legacy `MediaBrowserService`. */
    private fun resolveMediaSession(): ComponentName? {
        val pm = context.packageManager
        val discovered = CarAppDiscovery.queryMediaApps(context)
        discovered.firstOrNull()?.let { return it.component }
        for (action in listOf(MEDIA3_LIBRARY_ACTION, MEDIA_BROWSER_ACTION)) {
            val info =
                runCatching { pm.queryIntentServices(Intent(action), 0) }
                    .getOrDefault(emptyList())
                    .firstOrNull { it.serviceInfo?.packageName != context.packageName }
                    ?.serviceInfo
            if (info != null) return ComponentName(info.packageName, info.name)
        }
        return null
    }

    internal companion object {
        const val TAG = "MaAuto.Media"
        private const val MEDIA_BROWSER_ACTION = "android.media.browse.MediaBrowserService"
        private const val MEDIA3_LIBRARY_ACTION = "androidx.media3.session.MediaLibraryService"
        private const val ARTWORK_JPEG_QUALITY = 85

        /**
         * Resolves the component passed to [MediaSessionManager.getActiveSessions] and
         * [MediaSessionManager.addOnActiveSessionsChangedListener]: `null` when
         * `MEDIA_CONTENT_CONTROL` is granted, or [fallbackListener] otherwise.
         */
        internal fun resolveActiveSessionListenerComponent(
            context: Context,
            fallbackListener: ComponentName,
        ): ComponentName? {
            val granted =
                runCatching {
                    context.checkSelfPermission(android.Manifest.permission.MEDIA_CONTENT_CONTROL) ==
                        PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
            return if (granted) null else fallbackListener
        }

        internal fun selectBestPlatformController(
            controllers: List<PlatformMediaController>,
            preferredPackage: String? = null,
        ): PlatformMediaController? {
            if (controllers.isEmpty()) return null
            val playing =
                controllers.filter {
                    val s = it.playbackState?.state
                    s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
                }
            if (playing.isNotEmpty()) {
                return preferredPackage?.let { pkg -> playing.firstOrNull { it.packageName == pkg } }
                    ?: playing.first()
            }
            val showable = controllers.filter { hasShowablePlatformMetadata(it.metadata) }
            if (showable.isNotEmpty()) {
                return preferredPackage?.let { pkg -> showable.firstOrNull { it.packageName == pkg } }
                    ?: showable.first()
            }
            return null
        }

        internal fun extractMedia3NowPlaying(
            playerMetadata: MediaMetadata,
            itemMetadata: MediaMetadata?,
            isPlaying: Boolean,
            positionMs: Long,
            durationMs: Long,
            hasPrevious: Boolean,
            hasNext: Boolean,
            sourceIcon: Drawable? = null,
            packageName: String? = null,
            customActions: List<CarMediaCustomAction> = emptyList(),
            queue: List<CarMediaQueueItem> = emptyList(),
            activeQueueIndex: Int = -1,
            appLabel: String? = null,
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
                packageName = packageName,
                albumTitle = firstNonBlank(playerMetadata.albumTitle, itemMetadata?.albumTitle),
                artworkUri = (playerMetadata.artworkUri ?: itemMetadata?.artworkUri)?.toString(),
                isExplicit =
                    CarMediaMetadataExtras.isExplicitExtra(playerMetadata.extras) ||
                        CarMediaMetadataExtras.isExplicitExtra(itemMetadata?.extras),
                customActions = customActions,
                queue = queue,
                activeQueueIndex = activeQueueIndex,
                appLabel = appLabel,
            )

        internal fun extractPlatformNowPlaying(
            metadata: PlatformMediaMetadata?,
            state: PlaybackState?,
            artworkData: ByteArray? = null,
            sourceIcon: Drawable? = null,
            packageName: String? = null,
            customActions: List<CarMediaCustomAction> = emptyList(),
            queue: List<CarMediaQueueItem> = emptyList(),
            activeQueueIndex: Int = -1,
            appLabel: String? = null,
        ): NowPlayingInfo {
            val actions = state?.actions ?: 0L
            val artUri =
                firstNonBlank(
                    metadata?.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART_URI),
                    metadata?.getString(PlatformMediaMetadata.METADATA_KEY_ART_URI),
                    metadata?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
                )
            val explicit =
                runCatching { metadata?.getLong(CarMediaMetadataExtras.EXTRA_IS_EXPLICIT) == 1L }.getOrDefault(false)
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
                packageName = packageName,
                albumTitle = firstNonBlank(metadata?.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM)),
                artworkUri = artUri,
                isExplicit = explicit,
                customActions = customActions,
                queue = queue,
                activeQueueIndex = activeQueueIndex,
                appLabel = appLabel,
            )
        }

        internal fun selectPreferredNowPlaying(
            media3: NowPlayingInfo?,
            platform: NowPlayingInfo?,
            preferredPackage: String? = null,
        ): NowPlayingInfo? =
            pickPlayingNowPlaying(media3, platform)
                ?: pickShowableNowPlaying(media3, platform, preferredPackage)
                ?: media3
                ?: platform

        private fun pickPlayingNowPlaying(
            media3: NowPlayingInfo?,
            platform: NowPlayingInfo?,
        ): NowPlayingInfo? =
            when {
                platform?.playing == true && media3?.playing != true -> platform
                media3?.playing == true -> media3
                platform?.playing == true -> platform
                else -> null
            }

        private fun pickShowableNowPlaying(
            media3: NowPlayingInfo?,
            platform: NowPlayingInfo?,
            preferredPackage: String?,
        ): NowPlayingInfo? {
            val prefersPlatform =
                preferredPackage != null &&
                    platform?.packageName == preferredPackage &&
                    platform.shouldShowCard()
            return when {
                prefersPlatform -> platform
                media3?.shouldShowCard() == true -> media3
                platform?.shouldShowCard() == true -> platform
                else -> null
            }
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
