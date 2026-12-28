package com.vayunmathur.auto.platform

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One browsable or playable entry returned by a `MediaBrowserService` /
 * `MediaLibraryService` for the Coolwalk generic media browser (`Route.MediaApp`).
 */
data class CarMediaItem(
    val mediaId: String,
    val title: String,
    val subtitle: String? = null,
    val artworkData: ByteArray? = null,
    val artworkUri: String? = null,
    val browsable: Boolean = false,
    val playable: Boolean = false,
    val groupTitle: String? = null,
    val preferGrid: Boolean? = null,
    val isExplicit: Boolean = false,
    val isDownloaded: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CarMediaItem) return false
        return mediaId == other.mediaId &&
            title == other.title &&
            subtitle == other.subtitle &&
            artworkUri == other.artworkUri &&
            browsable == other.browsable &&
            playable == other.playable &&
            groupTitle == other.groupTitle &&
            preferGrid == other.preferGrid &&
            isExplicit == other.isExplicit &&
            isDownloaded == other.isDownloaded &&
            artworkMatches(other.artworkData)
    }

    private fun artworkMatches(other: ByteArray?): Boolean =
        when {
            artworkData == null && other == null -> true
            artworkData == null || other == null -> false
            else -> artworkData.contentEquals(other)
        }

    override fun hashCode(): Int {
        var result = mediaId.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + (subtitle?.hashCode() ?: 0)
        result = 31 * result + (artworkData?.contentHashCode() ?: 0)
        result = 31 * result + (artworkUri?.hashCode() ?: 0)
        result = 31 * result + browsable.hashCode()
        result = 31 * result + playable.hashCode()
        result = 31 * result + (groupTitle?.hashCode() ?: 0)
        result = 31 * result + (preferGrid?.hashCode() ?: 0)
        result = 31 * result + isExplicit.hashCode()
        result = 31 * result + isDownloaded.hashCode()
        return result
    }
}

/** One folder entry in the media browser's breadcrumb navigation stack. */
data class CarMediaFolder(
    val mediaId: String,
    val title: String,
)

/** Snapshot rendered by `CarMediaAppScreen` (`Route.MediaApp`). */
data class CarMediaBrowserState(
    val appId: String? = null,
    val packageName: String? = null,
    val appLabel: String = "",
    val appIcon: Drawable? = null,
    val loading: Boolean = false,
    val connected: Boolean = false,
    val rootId: String? = null,
    val tabs: List<CarMediaItem> = emptyList(),
    val activeTabId: String? = null,
    val breadcrumbs: List<CarMediaFolder> = emptyList(),
    val items: List<CarMediaItem> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Generic Coolwalk media browser & playback host powered by Media3 [MediaBrowser].
 *
 * Works transparently with BOTH legacy `android.media.browse.MediaBrowserService`
 * apps (Spotify, TIDAL, YouTube, YouTube Music, Apple Music, Pocket Casts,
 * Audible, VLC, Plexamp, AntennaPod) AND modern Media3 `MediaLibraryService`
 * apps (MA Music). Connects on demand when the user opens a [CarAppKind.MEDIA_BROWSER]
 * app, publishes root tabs, breadcrumbs, and folder items through [state], and
 * mirrors live playback updates into [onNowPlaying] so the Dashboard Media Card
 * and Rail Widget track whichever media app is playing.
 */
class CarMediaBrowserHost(
    context: Context,
    private val onNowPlaying: (NowPlayingInfo) -> Unit = {},
    private val onStateChanged: (CarMediaBrowserState) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(CarMediaBrowserState())

    /** Current browse hierarchy, tabs, loading, and error state. */
    val state: StateFlow<CarMediaBrowserState> = _state.asStateFlow()

    private fun setState(next: CarMediaBrowserState) {
        _state.value = next
        onStateChanged(next)
    }

    private fun updateState(transform: (CarMediaBrowserState) -> CarMediaBrowserState) {
        val next = transform(_state.value)
        _state.value = next
        onStateChanged(next)
    }

    private var browser: MediaBrowser? = null
    private var browserFuture: ListenableFuture<MediaBrowser>? = null
    private var activeApp: DiscoveredApp? = null
    private var rootExtras: Bundle? = null
    private val mediaItemCache = linkedMapOf<String, MediaItem>()

    /** Optional seam for unit tests to intercept `getLibraryRoot(params)` calls. */
    internal var libraryRootFetcher: (
        (MediaLibraryService.LibraryParams?) -> ListenableFuture<LibraryResult<MediaItem>>?
    )? = null

    @Volatile private var generation = 0

    private val playerListener =
        object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = publishNowPlaying()

            override fun onIsPlayingChanged(isPlaying: Boolean) = publishNowPlaying()

            override fun onPlaybackStateChanged(playbackState: Int) = publishNowPlaying()

            override fun onTimelineChanged(
                timeline: Timeline,
                reason: Int,
            ) = publishNowPlaying()

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) = publishNowPlaying()

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = publishNowPlaying()

            override fun onRepeatModeChanged(repeatMode: Int) = publishNowPlaying()
        }

    /** Connects to [app] and loads its root library tabs/items. Safe from any thread. */
    fun open(app: DiscoveredApp) {
        mainHandler.post {
            if (activeApp?.id == app.id && browser != null) {
                if (_state.value.items.isEmpty() && _state.value.tabs.isEmpty() && !_state.value.loading) {
                    loadLibraryRoot(generation)
                }
                return@post
            }
            releaseBrowserLocked()
            val tokenGen = ++generation
            activeApp = app
            setState(
                CarMediaBrowserState(
                    appId = app.id,
                    packageName = app.component.packageName,
                    appLabel = app.label.toString(),
                    appIcon = app.icon,
                    loading = true,
                    connected = false,
                ),
            )
            val future =
                runCatching {
                    MediaBrowser
                        .Builder(appContext, SessionToken(appContext, app.component))
                        .buildAsync()
                }.getOrElse { err ->
                    Log.status(TAG, "could not build MediaBrowser for ${app.component}", err)
                    updateState { it.copy(loading = false, errorMessage = err.message ?: "Unable to connect") }
                    return@post
                }
            browserFuture = future
            future.addListener(
                {
                    val connected = runCatching { future.get() }.getOrNull()
                    mainHandler.post { onConnected(tokenGen, future, connected) }
                },
                { it.run() },
            )
        }
    }

    /** Switches to root tab [mediaId], resetting nested breadcrumbs. Safe from any thread. */
    fun openTab(mediaId: String) {
        mainHandler.post {
            val tokenGen = generation
            updateState { selectTabState(it, mediaId) }
            loadChildren(tokenGen, mediaId)
        }
    }

    /** Drills into a browsable folder [item], or plays it when playable-only. Safe from any thread. */
    fun browseInto(item: CarMediaItem) {
        if (!item.browsable) {
            if (item.playable) playItem(item)
            return
        }
        mainHandler.post {
            val tokenGen = generation
            updateState { pushFolderState(it, item) }
            loadChildren(tokenGen, item.mediaId)
        }
    }

    /** Navigates up one breadcrumb level; returns true if popped, false if already at root/tab level. */
    fun navigateUp(): Boolean {
        val current = _state.value
        val (nextState, parentId) = popBreadcrumbState(current) ?: return false
        setState(nextState)
        mainHandler.post {
            val tokenGen = generation
            if (parentId != null) {
                loadChildren(tokenGen, parentId)
            } else {
                loadLibraryRoot(tokenGen)
            }
        }
        return true
    }

    /** Starts playback of [item] via the connected [MediaBrowser]. Safe from any thread. */
    fun playItem(item: CarMediaItem) {
        mainHandler.post {
            val active = browser ?: return@post
            val resolved =
                mediaItemCache[item.mediaId]
                    ?: MediaItem
                        .Builder()
                        .setMediaId(item.mediaId)
                        .setMediaMetadata(
                            MediaMetadata
                                .Builder()
                                .setTitle(item.title)
                                .setSubtitle(item.subtitle)
                                .build(),
                        ).build()
            runCatching {
                active.setMediaItem(resolved)
                active.prepare()
                active.play()
            }.onFailure { err ->
                Log.status(TAG, "playItem(${item.mediaId}) failed", err)
            }
            publishNowPlaying()
        }
    }

    /** Toggles play/pause on the connected browser if active. Safe from any thread. */
    fun playPause(): Boolean {
        val active = browser ?: return false
        mainHandler.post {
            runCatching {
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
        return true
    }

    /** Skips to the previous track on the connected browser if available. */
    fun previous(): Boolean {
        val active = browser ?: return false
        mainHandler.post {
            runCatching { if (active.hasPreviousMediaItem()) active.seekToPrevious() }
        }
        return true
    }

    /** Skips to the next track on the connected browser if available. */
    fun next(): Boolean {
        val active = browser ?: return false
        mainHandler.post {
            runCatching { if (active.hasNextMediaItem()) active.seekToNext() }
        }
        return true
    }

    /** Seeks to [positionMs] on the connected browser if available. */
    fun seekTo(positionMs: Long): Boolean {
        val active = browser ?: return false
        mainHandler.post {
            runCatching { active.seekTo(positionMs.coerceAtLeast(0L)) }
        }
        return true
    }

    /** Sends a custom playback action (or synthetic shuffle/repeat) to the connected browser. */
    fun sendCustomAction(actionId: String): Boolean {
        val active = browser ?: return false
        mainHandler.post {
            CarMediaMetadataExtras.dispatchMedia3CustomAction(active, actionId)
            publishNowPlaying()
        }
        return true
    }

    /** Jumps playback to queue [index] on the connected browser if within timeline bounds. */
    fun playQueueIndex(index: Int): Boolean {
        val active = browser ?: return false
        mainHandler.post {
            runCatching {
                if (index in 0 until active.mediaItemCount) {
                    active.seekToDefaultPosition(index)
                    active.play()
                }
            }
            publishNowPlaying()
        }
        return true
    }

    /** Releases the active browser and resets [state]. Safe from any thread. */
    fun release() {
        mainHandler.post {
            generation++
            releaseBrowserLocked()
            activeApp = null
            setState(CarMediaBrowserState())
        }
    }

    private fun releaseBrowserLocked() {
        browserFuture?.let { future -> runCatching { MediaBrowser.releaseFuture(future) } }
        browserFuture = null
        browser?.removeListener(playerListener)
        runCatching { browser?.release() }
        browser = null
        rootExtras = null
        mediaItemCache.clear()
    }

    private fun onConnected(
        tokenGen: Int,
        future: ListenableFuture<MediaBrowser>,
        connected: MediaBrowser?,
    ) {
        if (browserFuture === future) browserFuture = null
        if (tokenGen != generation) {
            if (connected != null) runCatching { connected.release() }
            return
        }
        if (connected == null) {
            updateState {
                it.copy(loading = false, connected = false, errorMessage = "Couldn't connect to ${it.appLabel}")
            }
            return
        }
        browser = connected
        connected.addListener(playerListener)
        updateState { it.copy(connected = true, errorMessage = null) }
        publishNowPlaying()
        loadLibraryRoot(tokenGen)
    }

    internal fun loadLibraryRoot(
        tokenGen: Int = generation,
        params: MediaLibraryService.LibraryParams? = buildAndroidAutoRootHints(),
    ) {
        val fetcher = libraryRootFetcher
        val active = browser
        if (fetcher == null && active == null) return
        val future =
            runCatching {
                if (fetcher != null) fetcher(params) else active?.getLibraryRoot(params)
            }.getOrElse { err ->
                if (params != null) {
                    Log.status(TAG, "getLibraryRoot with hints failed; retrying without hints", err)
                    loadLibraryRoot(tokenGen, params = null)
                    return
                }
                Log.status(TAG, "getLibraryRoot failed", err)
                updateState { it.copy(loading = false, errorMessage = err.message ?: "Unable to browse") }
                return
            }
        if (future == null) {
            onLibraryRoot(tokenGen, result = null, usedHints = params != null)
            return
        }
        future.addListener(
            {
                val result = runCatching { future.get() }.getOrNull()
                mainHandler.post { onLibraryRoot(tokenGen, result, usedHints = params != null) }
            },
            { it.run() },
        )
    }

    private fun onLibraryRoot(
        tokenGen: Int,
        result: LibraryResult<MediaItem>?,
        usedHints: Boolean,
    ) {
        if (tokenGen != generation) return
        val rootId = result?.value?.mediaId?.takeIf { it.isNotBlank() }
        if (result == null || result.resultCode != LibraryResult.RESULT_SUCCESS || rootId == null) {
            if (usedHints) {
                Log.status(TAG, "getLibraryRoot with hints returned no root; retrying with null params")
                loadLibraryRoot(tokenGen, params = null)
                return
            }
            updateState {
                it.copy(loading = false, errorMessage = "Library unavailable")
            }
            return
        }
        rootExtras = result.params?.extras ?: result.value?.mediaMetadata?.extras
        updateState { it.copy(rootId = rootId) }
        loadRootChildren(tokenGen, rootId)
    }

    private fun loadRootChildren(
        tokenGen: Int,
        rootId: String,
    ) {
        val active = browser ?: return
        val future =
            runCatching { active.getChildren(rootId, 0, PAGE_SIZE, null) }.getOrElse { err ->
                Log.status(TAG, "getChildren(root) failed", err)
                updateState { it.copy(loading = false, errorMessage = err.message ?: "Unable to load items") }
                return
            }
        future.addListener(
            {
                val result = runCatching { future.get() }.getOrNull()
                mainHandler.post { onRootChildren(tokenGen, result) }
            },
            { it.run() },
        )
    }

    private fun onRootChildren(
        tokenGen: Int,
        result: LibraryResult<com.google.common.collect.ImmutableList<MediaItem>>?,
    ) {
        if (tokenGen != generation) return
        val raw =
            if (result != null && result.resultCode == LibraryResult.RESULT_SUCCESS) {
                result.value.orEmpty()
            } else {
                updateState { it.copy(loading = false, errorMessage = "Unable to load library") }
                return
            }
        val mapped = cacheAndMap(raw, parentExtras = result.params?.extras ?: rootExtras)
        val (nextState, firstTabId) = applyRootChildrenState(_state.value, mapped)
        setState(nextState)
        if (firstTabId != null) {
            loadChildren(tokenGen, firstTabId)
        }
    }

    private fun loadChildren(
        tokenGen: Int,
        parentId: String,
    ) {
        val active = browser ?: return
        val future =
            runCatching { active.getChildren(parentId, 0, PAGE_SIZE, null) }.getOrElse { err ->
                Log.status(TAG, "getChildren($parentId) failed", err)
                updateState { it.copy(loading = false, errorMessage = err.message ?: "Unable to load folder") }
                return
            }
        future.addListener(
            {
                val result = runCatching { future.get() }.getOrNull()
                mainHandler.post { onFolderChildren(tokenGen, parentId, result) }
            },
            { it.run() },
        )
    }

    private fun onFolderChildren(
        tokenGen: Int,
        parentId: String,
        result: LibraryResult<com.google.common.collect.ImmutableList<MediaItem>>?,
    ) {
        if (tokenGen != generation) return
        if (result == null || result.resultCode != LibraryResult.RESULT_SUCCESS) {
            updateState { it.copy(loading = false, items = emptyList(), errorMessage = "Unable to load folder") }
            return
        }
        val parentExtras = result.params?.extras ?: mediaItemCache[parentId]?.mediaMetadata?.extras ?: rootExtras
        val mapped = cacheAndMap(result.value.orEmpty(), parentExtras = parentExtras)
        updateState { applyFolderChildrenState(it, mapped) }
    }

    private fun cacheAndMap(
        items: List<MediaItem>,
        parentExtras: Bundle? = null,
    ): List<CarMediaItem> {
        val out = ArrayList<CarMediaItem>(items.size)
        for (raw in items) {
            val id = raw.mediaId.takeIf { it.isNotBlank() } ?: continue
            mediaItemCache[id] = raw
            out += mapMediaItem(raw, parentExtras = parentExtras)
        }
        return out
    }

    private fun publishNowPlaying() {
        val active = browser ?: return
        val pkg = activeApp?.component?.packageName ?: active.connectedToken?.packageName
        val icon =
            activeApp?.icon
                ?: pkg?.let { p -> runCatching { appContext.packageManager.getApplicationIcon(p) }.getOrNull() }
        val customActions = CarMediaMetadataExtras.extractMedia3CustomActions(active)
        val (queue, activeQueueIndex) = CarMediaMetadataExtras.extractMedia3Queue(active)
        val snapshot =
            MediaPlaybackMonitor.extractMedia3NowPlaying(
                playerMetadata = active.mediaMetadata,
                itemMetadata = active.currentMediaItem?.mediaMetadata,
                isPlaying = active.isPlaying,
                positionMs = active.currentPosition,
                durationMs = active.duration,
                hasPrevious = active.hasPreviousMediaItem(),
                hasNext = active.hasNextMediaItem(),
                sourceIcon = icon,
                packageName = pkg,
                customActions = customActions,
                queue = queue,
                activeQueueIndex = activeQueueIndex,
                appLabel = activeApp?.label?.toString()?.takeIf(String::isNotBlank),
            )
        if (snapshot.shouldShowCard()) {
            onNowPlaying(snapshot)
        }
    }

    internal companion object {
        private const val TAG = "MaAuto.MediaBrowser"
        private const val PAGE_SIZE = 50
        private const val MAX_ROOT_TABS = 6
        internal const val EXTRA_CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        internal const val EXTRA_CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        internal const val EXTRA_CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        internal const val EXTRA_SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
        internal const val EXTRA_MEDIA_ART_SIZE_HINT_PIXELS = "android.media.extras.MEDIA_ART_SIZE_HINT_PIXELS"
        internal const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1
        internal const val CONTENT_STYLE_GRID_ITEM_HINT_VALUE = 2
        internal const val MEDIA_ART_SIZE_HINT_PX = 512

        /** Builds standard Android Auto root-hint [MediaLibraryService.LibraryParams]. */
        internal fun buildAndroidAutoRootHints(): MediaLibraryService.LibraryParams {
            val extras =
                Bundle().apply {
                    putBoolean(EXTRA_CONTENT_STYLE_SUPPORTED, true)
                    putInt(EXTRA_CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_GRID_ITEM_HINT_VALUE)
                    putInt(EXTRA_CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
                    putBoolean(EXTRA_SEARCH_SUPPORTED, true)
                    putInt(EXTRA_MEDIA_ART_SIZE_HINT_PIXELS, MEDIA_ART_SIZE_HINT_PX)
                }
            return MediaLibraryService.LibraryParams
                .Builder()
                .setExtras(extras)
                .build()
        }

        /** Maps a Media3 [MediaItem] to a UI-ready [CarMediaItem], parsing Android Auto `MediaConstants` extras. */
        internal fun mapMediaItem(
            item: MediaItem,
            parentExtras: Bundle? = null,
        ): CarMediaItem {
            val meta = item.mediaMetadata
            val title =
                listOf(meta.displayTitle, meta.title)
                    .firstNotNullOfOrNull { it?.toString()?.takeIf(String::isNotBlank) }
                    ?: item.mediaId
            val subtitle =
                listOf(meta.subtitle, meta.artist, meta.albumTitle, meta.description)
                    .firstNotNullOfOrNull { it?.toString()?.takeIf(String::isNotBlank) }
            val isBrowsable = meta.isBrowsable == true
            val inheritedGrid = CarMediaMetadataExtras.extractFolderGridHint(parentExtras, forBrowsable = isBrowsable)
            val parsedExtras =
                CarMediaMetadataExtras.parseItemExtras(
                    extras = meta.extras,
                    isBrowsable = isBrowsable,
                    inheritedPreferGrid = inheritedGrid,
                )
            return CarMediaItem(
                mediaId = item.mediaId,
                title = title,
                subtitle = subtitle,
                artworkData = meta.artworkData,
                artworkUri = meta.artworkUri?.toString(),
                browsable = isBrowsable,
                playable = meta.isPlayable == true || !isBrowsable,
                groupTitle = parsedExtras.groupTitle,
                preferGrid = parsedExtras.preferGrid,
                isExplicit = parsedExtras.isExplicit,
                isDownloaded = parsedExtras.isDownloaded,
            )
        }

        /**
         * Pure state reducer for root library children: promotes browsable root
         * items into tabs (selecting the first tab for immediate child fetch), or
         * renders direct playable items when the root has no browsable folders.
         */
        internal fun applyRootChildrenState(
            current: CarMediaBrowserState,
            children: List<CarMediaItem>,
        ): Pair<CarMediaBrowserState, String?> {
            val browsableTabs = children.filter { it.browsable }.take(MAX_ROOT_TABS)
            return if (browsableTabs.isNotEmpty()) {
                val firstTab = browsableTabs.first()
                current.copy(
                    tabs = browsableTabs,
                    activeTabId = firstTab.mediaId,
                    breadcrumbs = emptyList(),
                    items = emptyList(),
                    loading = true,
                    errorMessage = null,
                ) to firstTab.mediaId
            } else {
                current.copy(
                    tabs = emptyList(),
                    activeTabId = null,
                    breadcrumbs = emptyList(),
                    items = children,
                    loading = false,
                    errorMessage = null,
                ) to null
            }
        }

        /** Pure state reducer for switching top-level root tabs. */
        internal fun selectTabState(
            current: CarMediaBrowserState,
            tabMediaId: String,
        ): CarMediaBrowserState =
            current.copy(
                activeTabId = tabMediaId,
                breadcrumbs = emptyList(),
                items = emptyList(),
                loading = true,
                errorMessage = null,
            )

        /** Pure state reducer for drilling into a browsable folder. */
        internal fun pushFolderState(
            current: CarMediaBrowserState,
            folder: CarMediaItem,
        ): CarMediaBrowserState =
            current.copy(
                breadcrumbs = current.breadcrumbs + CarMediaFolder(folder.mediaId, folder.title),
                items = emptyList(),
                loading = true,
                errorMessage = null,
            )

        /** Pure state reducer for popping one breadcrumb level; null when already at root/tab level. */
        internal fun popBreadcrumbState(current: CarMediaBrowserState): Pair<CarMediaBrowserState, String?>? {
            if (current.breadcrumbs.isEmpty()) return null
            val remaining = current.breadcrumbs.dropLast(1)
            val parentId = remaining.lastOrNull()?.mediaId ?: current.activeTabId ?: current.rootId
            return current.copy(
                breadcrumbs = remaining,
                items = emptyList(),
                loading = true,
                errorMessage = null,
            ) to parentId
        }

        /** Pure state reducer when a folder's children arrive. */
        internal fun applyFolderChildrenState(
            current: CarMediaBrowserState,
            children: List<CarMediaItem>,
        ): CarMediaBrowserState =
            current.copy(
                items = children,
                loading = false,
                errorMessage = null,
            )
    }
}
