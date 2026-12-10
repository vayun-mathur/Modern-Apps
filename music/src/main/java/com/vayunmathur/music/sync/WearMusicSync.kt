package com.vayunmathur.music.sync

import android.content.Context
import androidx.media3.common.Player
import com.vayunmathur.library.util.ManyManyMatching
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.music.WearAlbum
import com.vayunmathur.library.wearlink.music.WearArtist
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.music.WearPlaylist
import com.vayunmathur.library.wearlink.music.WearSearchRequest
import com.vayunmathur.library.wearlink.music.WearTrack
import com.vayunmathur.library.wearlink.music.capWearTrack
import com.vayunmathur.library.wearlink.music.effectiveWearPageCursor
import com.vayunmathur.library.wearlink.music.paginateWearPage
import com.vayunmathur.music.MainActivity
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import com.vayunmathur.music.platform.FormFactor
import com.vayunmathur.music.platform.PlaybackManager
import com.vayunmathur.music.platform.PlaybackSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicLong

/**
 * Phone side of the Music wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns): serves
 * bounded page snapshots from the phone library, streams now-playing
 * state, and executes watch ops in the phone playback service. The
 * catalog and all audio stay here. With the Watch app absent the node
 * reports `NotInstalled`/`Unavailable` and the sync stays idle; playback
 * state republishes on conduit `Connected`.
 */
object WearMusicSync {
    private const val PLAYER_READY_TIMEOUT_MS = 5_000L
    private const val SYNC_TRIGGER_TIMEOUT_MS = 6_000L
    private const val QUEUE_WINDOW_LEAD = 5

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null
    private val generation = AtomicLong(0L)
    private val opDeduplicator = WearOpDeduplicator()

    @Volatile
    private var lastPlayback: WearPlaybackState? = null

    /** Monotonic epoch-millisecond generation so phone restarts never go backwards. */
    internal fun nextGeneration(nowMs: Long = System.currentTimeMillis()): Long =
        generation.updateAndGet { prev -> maxOf(prev + 1L, nowMs) }

    /**
     * Start phone-side conduit sync (call from the app's main activity once).
     * No-op on a watch: there the watch-side bridge ([WearLinkBridge]) runs
     * instead, and this phone node (catalog, playback) must never start.
     */
    fun start(context: Context) {
        if (FormFactor.isWatch(context)) return
        val appContext = context.applicationContext
        if (node != null) return
        synchronized(this) {
            if (node != null) return
            val listener = object : WearLinkListener {
                override fun onMessage(path: String, body: ByteArray) {
                    if (path.endsWith("/open-on-phone")) {
                        OpenOnPhoneLauncher.launch(appContext, MainActivity::class.java, body.decodeToString())
                        return
                    }
                    val text = body.decodeToString()
                    when (path) {
                        WearMusicProtocol.PAGE_REQUEST_PATH -> runCatching {
                            WearMusicProtocol.json.decodeFromString<WearPageRequest>(text)
                        }.onSuccess { scope.launch { publishPage(appContext, it) } }
                        WearMusicProtocol.SEARCH_REQUEST_PATH -> runCatching {
                            WearMusicProtocol.json.decodeFromString<WearSearchRequest>(text)
                        }.onSuccess { req ->
                            scope.launch {
                                publishPage(
                                    appContext,
                                    WearPageRequest(WearPageId(WearPageKey.SEARCH, query = req.query), req.cursor),
                                )
                            }
                        }
                        WearMusicProtocol.OP_PATH -> runCatching {
                            WearMusicProtocol.json.decodeFromString<WearMusicOp>(text)
                        }.onSuccess { op -> scope.launch { executeOp(appContext, op) } }
                    }
                }
            }
            // Conduit appId = first path segment of the music paths (the
            // ConduitProtocol route key), not the RFCOMM handshake capability.
            val created = WearLinkClientNode(
                appContext,
                ConduitProtocol.routeKey(WearMusicProtocol.PAGE_PATH),
                listener,
            )
            node = created
            scope.launch {
                var wasConnected = false
                created.state.collect { linkState ->
                    val connected = linkState is WearLinkState.Connected
                    if (connected && !wasConnected) republishPlayback()
                    wasConnected = connected
                }
            }
            created.start()
            observePlayback(appContext)
        }
    }

    private fun observePlayback(
        context: Context,
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    ) {
        val playback = PlaybackManager.getInstance(context)
        scope.launch {
            // Wait for the real MediaController before emitting anything so
            // cold-start default empty flows never wipe watch now-playing state.
            val player = playback.player.filterNotNull().first()
            val coreFlow = combine(
                playback.isPlaying,
                playback.currentMediaItem,
                playback.shuffleMode,
                playback.repeatMode,
                playback.duration,
            ) { _, _, _, _, _ -> Unit }
            combine(
                coreFlow,
                playback.playbackRevision,
                playback.currentSourceName,
            ) { _, _, sourceName -> sourceName.orEmpty() }
                .collect { sourceName ->
                    val state = snapshotPlayback(context, player, sourceName, mainDispatcher)
                    lastPlayback = state
                    publishPlaybackState(state)
                }
        }
    }

    private suspend fun snapshotPlayback(
        context: Context,
        player: Player,
        sourceName: String,
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    ): WearPlaybackState {
        val base = withContext(mainDispatcher) {
            buildPlaybackStateFromPlayer(player, sourceName)
        }
        val trackId = base.trackId
        if (base.album.isNotEmpty() || trackId == null) return base
        val lookedUpAlbum = try {
            MusicRepository.get(context).getAllMusic().firstOrNull { it.id == trackId }?.album.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            ""
        }
        return if (lookedUpAlbum.isNotEmpty()) {
            base.copy(album = lookedUpAlbum.take(WearMusicProtocol.MAX_NAME_CHARS))
        } else {
            base
        }
    }

    private suspend fun publishPlaybackState(state: WearPlaybackState): Boolean =
        node?.putData(
            WearMusicProtocol.PLAYBACK_PATH,
            WearMusicProtocol.json.encodeToString(state).encodeToByteArray(),
        ) ?: false

    /**
     * Push the latest playback state now, on request from outside this
     * process's own triggers (async fire-and-forget entry point).
     */
    fun triggerPush(context: Context) {
        scope.launch { triggerPushAndWait(context) }
    }

    /**
     * Starts the conduit node, waits (up to [timeoutMs]) for bind/connect,
     * and suspends until the playback state publish finishes so a
     * [ConduitSyncTriggerReceiver] does not finish `goAsync()` early.
     */
    suspend fun triggerPushAndWait(
        context: Context,
        timeoutMs: Long = SYNC_TRIGGER_TIMEOUT_MS,
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    ): Boolean {
        if (FormFactor.isWatch(context)) return false
        val appContext = context.applicationContext
        start(appContext)
        val activeNode = node ?: return false
        return awaitConnectedAndPublish(
            linkStates = activeNode.state,
            timeoutMs = timeoutMs,
        ) {
            if (lastPlayback == null) {
                val playback = PlaybackManager.getInstance(appContext)
                val player = playback.player.filterNotNull().first()
                lastPlayback = snapshotPlayback(
                    appContext,
                    player,
                    playback.currentSourceName.value.orEmpty(),
                    mainDispatcher,
                )
            }
            republishPlayback()
        }
    }

    /** Republish the latest playback state when the conduit link (re)connects. */
    private suspend fun republishPlayback(): Boolean {
        val state = lastPlayback ?: return false
        return publishPlaybackState(state)
    }

    private suspend fun publishPage(context: Context, request: WearPageRequest) {
        val snapshot = buildPage(context, request)
        node?.putData(
            WearMusicProtocol.PAGE_PATH,
            WearMusicProtocol.json.encodeToString(snapshot).encodeToByteArray(),
        )
    }

    /** Builds one bounded page from the phone library; ordering matches the phone tabs. */
    suspend fun buildPage(context: Context, request: WearPageRequest): WearPageSnapshot {
        val repo = MusicRepository.get(context)
        val allTracks = repo.getAllMusic()
        val gen = nextGeneration()
        fun tracksPage(tracks: List<Music>): WearPageSnapshot {
            val (slice, next) = paginateWearPage(tracks.map { it.toWear() }, request.cursor)
            return WearPageSnapshot(
                page = request.page,
                generation = gen,
                tracks = slice.map(::capWearTrack),
                nextCursor = next,
                totalCount = tracks.size,
                cursor = effectiveWearPageCursor(tracks.size, request.cursor),
            )
        }
        return when (request.page.key) {
            WearPageKey.HOME, WearPageKey.TRACKS -> tracksPage(allTracks)
            WearPageKey.ALBUMS -> {
                val albums = repo.getAllAlbums()
                val tracksByAlbum = allTracks.groupBy { it.albumId }
                val wearAlbums = albums.map { album ->
                    val albumTracks = tracksByAlbum[album.id].orEmpty()
                    WearAlbum(
                        id = album.id,
                        name = album.name.take(WearMusicProtocol.MAX_NAME_CHARS),
                        artistName = wearAlbumArtistName(albumTracks).take(WearMusicProtocol.MAX_NAME_CHARS),
                        trackCount = albumTracks.size,
                    )
                }
                val (slice, next) = paginateWearPage(wearAlbums, request.cursor)
                WearPageSnapshot(
                    page = request.page,
                    generation = gen,
                    albums = slice,
                    nextCursor = next,
                    totalCount = wearAlbums.size,
                    cursor = effectiveWearPageCursor(wearAlbums.size, request.cursor),
                )
            }
            WearPageKey.ARTISTS -> {
                val artists = repo.getAllArtists()
                val albumCountsByArtist = allTracks.groupBy { it.artistId }
                    .mapValues { (_, songs) -> songs.map { it.albumId }.distinct().size }
                val wearArtists = artists.map { artist ->
                    WearArtist(
                        id = artist.id,
                        name = artist.name.take(WearMusicProtocol.MAX_NAME_CHARS),
                        albumCount = albumCountsByArtist[artist.id] ?: 0,
                    )
                }
                val (slice, next) = paginateWearPage(wearArtists, request.cursor)
                WearPageSnapshot(
                    page = request.page,
                    generation = gen,
                    artists = slice,
                    nextCursor = next,
                    totalCount = wearArtists.size,
                    cursor = effectiveWearPageCursor(wearArtists.size, request.cursor),
                )
            }
            WearPageKey.PLAYLISTS -> {
                val playlists = repo.getAllPlaylists()
                val liveTrackIds = allTracks.mapTo(HashSet()) { it.id }
                val wearPlaylists = playlists.map { playlist ->
                    WearPlaylist(
                        id = playlist.id,
                        name = playlist.name.take(WearMusicProtocol.MAX_NAME_CHARS),
                        trackCount = repo.getFromRight(playlist.id, TYPE_MUSIC_PLAYLIST).count { it in liveTrackIds },
                    )
                }
                val (slice, next) = paginateWearPage(wearPlaylists, request.cursor)
                WearPageSnapshot(
                    page = request.page,
                    generation = gen,
                    playlists = slice,
                    nextCursor = next,
                    totalCount = wearPlaylists.size,
                    cursor = effectiveWearPageCursor(wearPlaylists.size, request.cursor),
                )
            }
            WearPageKey.ALBUM_DETAIL -> tracksPage(wearAlbumTracks(allTracks, request.page.entityId))
            WearPageKey.ARTIST_DETAIL -> tracksPage(allTracks.filter { it.artistId == request.page.entityId })
            WearPageKey.PLAYLIST_DETAIL -> {
                val ids = repo.getFromRight(request.page.entityId, TYPE_MUSIC_PLAYLIST)
                val byId = allTracks.associateBy { it.id }
                tracksPage(ids.mapNotNull { byId[it] })
            }
            WearPageKey.SEARCH -> {
                val q = request.page.query.lowercase()
                tracksPage(
                    allTracks.filter {
                        q.isEmpty() || it.title.lowercase().contains(q) ||
                            it.artist.lowercase().contains(q) || it.album.lowercase().contains(q)
                    },
                )
            }
            WearPageKey.QUEUE, WearPageKey.NOW_PLAYING, WearPageKey.SETTINGS ->
                WearPageSnapshot(request.page, gen, totalCount = 0)
        }
    }

    /** Executes one watch op in the phone playback service / library. */
    suspend fun executeOp(
        context: Context,
        op: WearMusicOp,
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    ) {
        val repo = MusicRepository.get(context)
        when (op.kind) {
            WearOpKind.ADD_TO_QUEUE -> return
            WearOpKind.ADD_TO_PLAYLIST,
            WearOpKind.CREATE_PLAYLIST -> {
                executeLibraryOp(
                    op = op,
                    deduplicator = opDeduplicator,
                    getPlaylists = { repo.getAllPlaylists() },
                    createPlaylist = { name -> repo.upsertPlaylist(Playlist(name = name)) },
                    addTrackToPlaylist = { trackId, playlistId ->
                        repo.upsertMatching(ManyManyMatching(trackId, playlistId, TYPE_MUSIC_PLAYLIST))
                    },
                    publishPageRequest = { req -> publishPage(context, req) },
                )
                return
            }
            else -> Unit
        }

        val playback = PlaybackManager.getInstance(context)
        val controller = object : WearPlaybackController {
            override val playerFlow: Flow<Player?> = playback.player
            override fun playSong(songs: List<Music>, startWithIndex: Int, sourceId: String?, sourceName: String?) =
                playback.playSong(songs, startWithIndex, sourceId, sourceName)
            override fun playShuffled(songs: List<Music>, sourceId: String?, sourceName: String?) =
                playback.playShuffled(songs, sourceId, sourceName)
            override fun togglePlayPause() { playback.togglePlayPause() }
            override fun seekTo(pos: Long) = playback.seekTo(pos)
            override fun skipNext() { playback.skipNext() }
            override fun skipPrevious() { playback.skipPrevious() }
            override fun toggleShuffle() = playback.toggleShuffle()
            override fun toggleRepeat() = playback.toggleRepeat()
        }
        executePlaybackOp(
            op = op,
            controller = controller,
            deduplicator = opDeduplicator,
            loadTracks = { repo.getAllMusic() },
            loadAlbumName = { id -> repo.getAllAlbums().find { it.id == id }?.name.orEmpty() },
            loadArtistName = { id -> repo.getAllArtists().find { it.id == id }?.name.orEmpty() },
            loadPlaylist = { id ->
                val ids = repo.getFromRight(id, TYPE_MUSIC_PLAYLIST)
                val name = repo.getAllPlaylists().find { it.id == id }?.name.orEmpty()
                ids to name
            },
            onDuplicate = { republishPlayback() },
            mainDispatcher = mainDispatcher,
            playerReadyTimeoutMs = PLAYER_READY_TIMEOUT_MS,
        )
    }

    internal suspend fun executeLibraryOp(
        op: WearMusicOp,
        deduplicator: WearOpDeduplicator,
        getPlaylists: suspend () -> List<Playlist>,
        createPlaylist: suspend (String) -> Unit,
        addTrackToPlaylist: suspend (Long, Long) -> Unit,
        publishPageRequest: suspend (WearPageRequest) -> Unit,
    ): Boolean = when (op.kind) {
        WearOpKind.ADD_TO_PLAYLIST -> {
            if (op.trackIds.isEmpty()) {
                false
            } else {
                if (deduplicator.tryAcquire(op.opId)) {
                    op.trackIds.forEach { trackId -> addTrackToPlaylist(trackId, op.entityId) }
                }
                publishPageRequest(
                    WearPageRequest(WearPageId(WearPageKey.PLAYLIST_DETAIL, entityId = op.entityId)),
                )
                true
            }
        }
        WearOpKind.CREATE_PLAYLIST -> {
            val name = op.text.trim()
            if (name.isEmpty()) {
                false
            } else {
                if (deduplicator.tryAcquire(op.opId)) {
                    if (getPlaylists().none { it.name == name }) {
                        createPlaylist(name)
                    }
                }
                publishPageRequest(WearPageRequest(WearPageId(WearPageKey.PLAYLISTS)))
                true
            }
        }
        else -> false
    }

    internal suspend fun executePlaybackOp(
        op: WearMusicOp,
        controller: WearPlaybackController,
        deduplicator: WearOpDeduplicator,
        loadTracks: suspend () -> List<Music> = { emptyList() },
        loadAlbumName: suspend (Long) -> String = { "" },
        loadArtistName: suspend (Long) -> String = { "" },
        loadPlaylist: suspend (Long) -> Pair<List<Long>, String> = { emptyList<Long>() to "" },
        onDuplicate: suspend () -> Unit = {},
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        playerReadyTimeoutMs: Long = PLAYER_READY_TIMEOUT_MS,
    ): Boolean {
        if (op.opId.isNotBlank() && deduplicator.isSeen(op.opId)) {
            onDuplicate()
            return false
        }

        val readyPlayer = withTimeoutOrNull(playerReadyTimeoutMs) {
            controller.playerFlow.filterNotNull().first()
        } ?: return false

        if (!deduplicator.tryAcquire(op.opId)) {
            onDuplicate()
            return false
        }

        val allTracks = if (op.kind in trackLoadingOpKinds) loadTracks() else emptyList()
        val byId = allTracks.associateBy { it.id }
        val albumName = if (op.kind == WearOpKind.PLAY_ALBUM) {
            op.sourceName.ifBlank { loadAlbumName(op.entityId) }
        } else {
            ""
        }
        val artistName = if (op.kind == WearOpKind.PLAY_ARTIST) {
            op.sourceName.ifBlank { loadArtistName(op.entityId) }
        } else {
            ""
        }
        val playlistTracksAndName = if (op.kind == WearOpKind.PLAY_PLAYLIST) {
            val (ids, loadedName) = loadPlaylist(op.entityId)
            ids.mapNotNull { byId[it] } to op.sourceName.ifBlank { loadedName }
        } else {
            emptyList<Music>() to ""
        }

        dispatchPlaybackOp(
            op = op,
            player = readyPlayer,
            controller = controller,
            allTracks = allTracks,
            byId = byId,
            albumName = albumName,
            artistName = artistName,
            playlistTracks = playlistTracksAndName.first,
            playlistName = playlistTracksAndName.second,
            mainDispatcher = mainDispatcher,
        )
        return true
    }

    private val trackLoadingOpKinds = setOf(
        WearOpKind.PLAY_TRACKS,
        WearOpKind.PLAY_SHUFFLED,
        WearOpKind.PLAY_ALBUM,
        WearOpKind.PLAY_ARTIST,
        WearOpKind.PLAY_PLAYLIST,
    )

    private suspend fun dispatchPlaybackOp(
        op: WearMusicOp,
        player: Player,
        controller: WearPlaybackController,
        allTracks: List<Music>,
        byId: Map<Long, Music>,
        albumName: String,
        artistName: String,
        playlistTracks: List<Music>,
        playlistName: String,
        mainDispatcher: CoroutineDispatcher,
    ) = withContext(mainDispatcher) {
        when (op.kind) {
            WearOpKind.PLAY_TRACKS -> {
                val (tracks, startIndex) = resolvePlayTracks(op.trackIds, op.startIndex, byId)
                if (tracks.isNotEmpty()) {
                    controller.playSong(
                        tracks,
                        startIndex,
                        sourceId = op.sourceId.ifBlank { null },
                        sourceName = op.sourceName.ifBlank { null },
                    )
                }
            }
            WearOpKind.PLAY_SHUFFLED -> {
                val tracks = op.trackIds.mapNotNull { byId[it] }
                if (tracks.isNotEmpty()) {
                    controller.playShuffled(
                        tracks,
                        sourceId = op.sourceId.ifBlank { null },
                        sourceName = op.sourceName.ifBlank { null },
                    )
                }
            }
            WearOpKind.TOGGLE_PLAY_PAUSE -> controller.togglePlayPause()
            WearOpKind.SEEK -> {
                val duration = player.duration
                val target = op.positionMs.coerceAtLeast(0L)
                    .let { pos -> if (duration > 0L) pos.coerceAtMost(duration) else pos }
                controller.seekTo(target)
            }
            WearOpKind.SKIP_NEXT -> controller.skipNext()
            WearOpKind.SKIP_PREVIOUS -> controller.skipPrevious()
            WearOpKind.TOGGLE_SHUFFLE -> controller.toggleShuffle()
            WearOpKind.CYCLE_REPEAT -> controller.toggleRepeat()
            WearOpKind.PLAY_ALBUM -> {
                val tracks = wearAlbumTracks(allTracks, op.entityId)
                if (tracks.isNotEmpty()) {
                    controller.playSong(
                        tracks,
                        0,
                        sourceId = PlaybackSource.Album(op.entityId).id,
                        sourceName = albumName.ifBlank { null },
                    )
                }
            }
            WearOpKind.PLAY_ARTIST -> {
                val tracks = allTracks.filter { it.artistId == op.entityId }
                if (tracks.isNotEmpty()) {
                    controller.playSong(
                        tracks,
                        0,
                        sourceId = PlaybackSource.Artist(op.entityId).id,
                        sourceName = artistName.ifBlank { null },
                    )
                }
            }
            WearOpKind.PLAY_PLAYLIST -> {
                if (playlistTracks.isNotEmpty()) {
                    controller.playSong(
                        playlistTracks,
                        0,
                        sourceId = PlaybackSource.Playlist(op.entityId).id,
                        sourceName = playlistName.ifBlank { null },
                    )
                }
            }
            WearOpKind.ADD_TO_QUEUE,
            WearOpKind.ADD_TO_PLAYLIST,
            WearOpKind.CREATE_PLAYLIST -> Unit
        }
    }

    /**
     * Resolves a watch `PLAY_TRACKS` op against the current phone library while
     * preserving the tapped track even when earlier tracks in the list were deleted.
     */
    internal fun resolvePlayTracks(
        trackIds: List<Long>,
        startIndex: Int,
        byId: Map<Long, Music>,
    ): Pair<List<Music>, Int> {
        val targetId = trackIds.getOrNull(startIndex)
        val indexed = trackIds.mapIndexedNotNull { origIdx, id -> byId[id]?.let { origIdx to it } }
        if (indexed.isEmpty()) return emptyList<Music>() to 0
        val songs = indexed.map { it.second }
        val resolvedIndex = indexed.indexOfFirst { it.first == startIndex }
            .takeIf { it >= 0 }
            ?: targetId?.let { id -> songs.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
            ?: startIndex.coerceIn(0, songs.lastIndex)
        return songs to resolvedIndex
    }

    /**
     * One album's tracks in disc/track order for the watch page and playback.
     *
     * The library list is title-sorted, so filtering it directly listed and
     * played an album alphabetically. Every other album consumer — the phone
     * album screen, the assistant intent, the car tree and the up-next queue —
     * sorts by disc/track (title as tie-break), so the watch does the same.
     */
    internal fun wearAlbumTracks(
        allTracks: List<Music>,
        albumId: Long,
    ): List<Music> =
        allTracks.filter { it.albumId == albumId }
            .sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))

    /** Matches the phone Album display: artist names joined, or "Various Artists" for >2 distinct artists. */
    internal fun wearAlbumArtistName(albumTracks: List<Music>): String {
        val distinctArtists = albumTracks.map { it.artist }.filter { it.isNotBlank() }.distinct()
        return when {
            distinctArtists.size > 2 -> "Various Artists"
            distinctArtists.isEmpty() -> ""
            else -> distinctArtists.joinToString()
        }
    }

    /** Builds a full [WearPlaybackState] from a live Media3 [Player] (must be called on player's thread). */
    internal fun buildPlaybackStateFromPlayer(
        player: Player,
        sourceName: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): WearPlaybackState {
        val item = player.currentMediaItem
        val trackId = item?.mediaId?.toLongOrNull()
        val meta = item?.mediaMetadata
        val isPlaying = player.isPlaying
        val rawDuration = player.duration
        val durationMs = if (rawDuration > 0L) rawDuration else 0L
        val positionMs = player.currentPosition.coerceAtLeast(0L)
            .let { pos -> if (durationMs > 0L) pos.coerceAtMost(durationMs) else pos }
        val (queue, queueIndex) = extractBoundedQueue(player, isPlaying)
        return WearPlaybackState(
            trackId = trackId,
            title = meta?.title?.toString().orEmpty().take(WearMusicProtocol.MAX_TITLE_CHARS),
            artist = meta?.artist?.toString().orEmpty().take(WearMusicProtocol.MAX_NAME_CHARS),
            album = meta?.albumTitle?.toString().orEmpty().take(WearMusicProtocol.MAX_NAME_CHARS),
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            queue = queue,
            queueIndex = queueIndex,
            sourceName = sourceName.take(WearMusicProtocol.MAX_NAME_CHARS),
            positionUpdatedAtMs = nowMs,
        )
    }

    /** Extracts up to [maxItems] tracks from [player]'s timeline windowed around the current index. */
    internal fun extractBoundedQueue(
        player: Player,
        isPlaying: Boolean,
        maxItems: Int = WearMusicProtocol.MAX_QUEUE_ITEMS,
    ): Pair<List<WearTrack>, Int> {
        val count = player.mediaItemCount
        if (count <= 0) return emptyList<WearTrack>() to -1
        val currentIndex = player.currentMediaItemIndex.takeIf { it in 0 until count } ?: -1
        val limit = maxItems.coerceAtLeast(1)
        val windowStart = if (count <= limit || currentIndex < 0) {
            0
        } else {
            (currentIndex - QUEUE_WINDOW_LEAD).coerceIn(0, count - limit)
        }
        val windowEnd = minOf(count, windowStart + limit)
        val tracks = buildList(windowEnd - windowStart) {
            for (i in windowStart until windowEnd) {
                val media = player.getMediaItemAt(i)
                val md = media.mediaMetadata
                add(
                    capWearTrack(
                        WearTrack(
                            id = media.mediaId.toLongOrNull() ?: i.toLong(),
                            title = md.title?.toString().orEmpty(),
                            artist = md.artist?.toString().orEmpty(),
                            album = md.albumTitle?.toString().orEmpty(),
                            isPlaying = i == currentIndex && isPlaying,
                        ),
                    ),
                )
            }
        }
        val relativeIndex = if (currentIndex in windowStart until windowEnd) currentIndex - windowStart else -1
        return tracks to relativeIndex
    }

    private fun Music.toWear(): WearTrack =
        WearTrack(id = id, title = title, artist = artist, album = album, durationMs = duration)
}

/** Thin transport seam over [PlaybackManager] so op execution is unit-testable off Android. */
internal interface WearPlaybackController {
    val playerFlow: Flow<Player?>
    fun playSong(songs: List<Music>, startWithIndex: Int, sourceId: String?, sourceName: String?)
    fun playShuffled(songs: List<Music>, sourceId: String?, sourceName: String?)
    fun togglePlayPause()
    fun seekTo(pos: Long)
    fun skipNext()
    fun skipPrevious()
    fun toggleShuffle()
    fun toggleRepeat()
}

/** Bounded FIFO set of recently executed watch op IDs so reconnects never double-execute an op. */
internal class WearOpDeduplicator(private val maxEntries: Int = 256) {
    private val seen = LinkedHashSet<String>()

    @Synchronized
    fun isSeen(opId: String): Boolean = opId.isNotBlank() && seen.contains(opId)

    @Synchronized
    fun tryAcquire(opId: String): Boolean {
        if (opId.isBlank()) return true
        if (!seen.add(opId)) return false
        while (seen.size > maxEntries) {
            val oldest = seen.iterator().next()
            seen.remove(oldest)
        }
        return true
    }
}

/**
 * Waits up to [timeoutMs] for [linkStates] to settle out of `Stopped`/`Connecting`;
 * runs [publish] only if it reaches [WearLinkState.Connected].
 */
internal suspend fun awaitConnectedAndPublish(
    linkStates: Flow<WearLinkState>,
    timeoutMs: Long,
    publish: suspend () -> Boolean,
): Boolean = withTimeoutOrNull(timeoutMs) {
    val settled = linkStates.first { state ->
        state !is WearLinkState.Stopped && state !is WearLinkState.Connecting
    }
    if (settled is WearLinkState.Connected) publish() else false
} ?: false
