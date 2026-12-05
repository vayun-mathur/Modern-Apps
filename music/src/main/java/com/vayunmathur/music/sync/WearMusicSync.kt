package com.vayunmathur.music.sync

import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.library.wearlink.music.WearAlbum
import com.vayunmathur.library.wearlink.music.WearArtist
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaylist
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.music.WearSearchRequest
import com.vayunmathur.library.wearlink.music.WearTrack
import com.vayunmathur.library.wearlink.music.capWearTrack
import com.vayunmathur.library.wearlink.music.paginateWearPage
import com.vayunmathur.music.platform.FormFactor
import com.vayunmathur.music.platform.PlaybackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null
    private var generation = 0L

    @Volatile
    private var lastPlayback: WearPlaybackState? = null

    /** Start phone-side conduit sync (call from the app's main activity once). No-op on a watch: there the watch-side bridge ([com.vayunmathur.music.sync.WearLinkBridge]) runs instead, and this phone node (catalog, playback) must never start. */
    fun start(context: Context) {
        if (FormFactor.isWatch(context)) return
        val appContext = context.applicationContext
        if (node != null) return
        synchronized(this) {
            if (node != null) return
            val listener = object : WearLinkListener {
                override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                runCatching { appContext.startActivity(Intent(appContext, com.vayunmathur.music.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("wear_open_id", body.decodeToString())) }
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

    private fun observePlayback(context: Context) {
        val playback = PlaybackManager.getInstance(context)
        scope.launch {
            combine(
                playback.isPlaying, playback.currentMediaItem, playback.shuffleMode, playback.repeatMode,
            ) { playing, item, shuffle, repeat ->
                WearPlaybackState(
                    title = item?.mediaMetadata?.title?.toString().orEmpty(),
                    artist = item?.mediaMetadata?.artist?.toString().orEmpty(),
                    album = item?.mediaMetadata?.albumTitle?.toString().orEmpty(),
                    isPlaying = playing,
                    positionMs = playback.currentPosition.value,
                    durationMs = playback.duration.value,
                    shuffle = shuffle,
                    repeatMode = repeat,
                )
            }.collect { state ->
                lastPlayback = state
                node?.putData(
                    WearMusicProtocol.PLAYBACK_PATH,
                    WearMusicProtocol.json.encodeToString(state).encodeToByteArray(),
                )
            }
        }
    }

    /**
     * Push the latest playback state now, on request from outside this
     * process's own triggers: the Watch app's scheduled sync-trigger
     * intent (see [ConduitSyncTriggerReceiver]). The same publish path
     * as the Connected trigger; library pages stay on-demand (the watch
     * asks for the page it opens), so playback is the only unsolicited
     * push. No-op on a watch ([start] gates the phone node there).
     */
    fun triggerPush(context: Context) {
        start(context)
        scope.launch { republishPlayback() }
    }

    /** Republish the latest playback state when the conduit link (re)connects. */
    private suspend fun republishPlayback() {
        val state = lastPlayback ?: return
        node?.putData(
            WearMusicProtocol.PLAYBACK_PATH,
            WearMusicProtocol.json.encodeToString(state).encodeToByteArray(),
        )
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
        val gen = ++generation
        fun tracksPage(tracks: List<com.vayunmathur.music.data.Music>): WearPageSnapshot {
            val (slice, next) = paginateWearPage(tracks.map { it.toWear() }, request.cursor)
            return WearPageSnapshot(
                page = request.page, generation = gen, tracks = slice.map(::capWearTrack),
                nextCursor = next, totalCount = tracks.size,
            )
        }
        return when (request.page.key) {
            WearPageKey.HOME, WearPageKey.TRACKS -> tracksPage(allTracks)
            WearPageKey.ALBUMS -> {
                val (slice, next) = paginateWearPage(
                    repo.getAllAlbums().map { WearAlbum(it.id, it.name) }, request.cursor,
                )
                WearPageSnapshot(request.page, gen, albums = slice, nextCursor = next, totalCount = repo.getAllAlbums().size)
            }
            WearPageKey.ARTISTS -> {
                val (slice, next) = paginateWearPage(
                    repo.getAllArtists().map { WearArtist(it.id, it.name) }, request.cursor,
                )
                WearPageSnapshot(request.page, gen, artists = slice, nextCursor = next, totalCount = repo.getAllArtists().size)
            }
            WearPageKey.PLAYLISTS -> {
                val (slice, next) = paginateWearPage(
                    repo.getAllPlaylists().map { WearPlaylist(it.id, it.name) }, request.cursor,
                )
                WearPageSnapshot(request.page, gen, playlists = slice, nextCursor = next, totalCount = repo.getAllPlaylists().size)
            }
            WearPageKey.ALBUM_DETAIL -> tracksPage(wearAlbumTracks(allTracks, request.page.entityId))
            WearPageKey.ARTIST_DETAIL -> tracksPage(allTracks.filter { it.artistId == request.page.entityId })
            WearPageKey.PLAYLIST_DETAIL -> {
                val ids = repo.getFromRight(request.page.entityId, com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST)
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
    suspend fun executeOp(context: Context, op: WearMusicOp) {
        val playback = PlaybackManager.getInstance(context)
        val repo = MusicRepository.get(context)
        val allTracks = repo.getAllMusic()
        val byId = allTracks.associateBy { it.id }
        when (op.kind) {
            WearOpKind.PLAY_TRACKS -> playback.playSong(
                op.trackIds.mapNotNull { byId[it] }, op.startIndex.coerceAtLeast(0),
            )
            WearOpKind.PLAY_SHUFFLED -> playback.playShuffled(op.trackIds.mapNotNull { byId[it] })
            WearOpKind.TOGGLE_PLAY_PAUSE -> playback.togglePlayPause()
            WearOpKind.SEEK -> playback.seekTo(op.positionMs)
            WearOpKind.SKIP_NEXT -> playback.skipNext()
            WearOpKind.SKIP_PREVIOUS -> playback.skipPrevious()
            WearOpKind.TOGGLE_SHUFFLE -> playback.toggleShuffle()
            WearOpKind.CYCLE_REPEAT -> playback.toggleRepeat()
            WearOpKind.PLAY_ALBUM -> {
                val tracks = wearAlbumTracks(allTracks, op.entityId)
                if (tracks.isNotEmpty()) playback.playSong(tracks, 0)
            }
            WearOpKind.PLAY_ARTIST -> {
                val tracks = allTracks.filter { it.artistId == op.entityId }
                if (tracks.isNotEmpty()) playback.playSong(tracks, 0)
            }
            WearOpKind.PLAY_PLAYLIST -> {
                val ids = repo.getFromRight(op.entityId, com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST)
                val tracks = ids.mapNotNull { byId[it] }
                if (tracks.isNotEmpty()) playback.playSong(tracks, 0)
            }
            WearOpKind.ADD_TO_QUEUE -> Unit // queue append runs through playSong on phone; no silent watch-side claim
            WearOpKind.ADD_TO_PLAYLIST -> op.trackIds.forEach {
                repo.upsertMatching(com.vayunmathur.library.util.ManyManyMatching(it, op.entityId, com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST))
            }
            WearOpKind.CREATE_PLAYLIST -> if (op.text.isNotBlank()) repo.upsertPlaylist(com.vayunmathur.music.data.Playlist(name = op.text))
        }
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
        allTracks: List<com.vayunmathur.music.data.Music>,
        albumId: Long,
    ): List<com.vayunmathur.music.data.Music> =
        allTracks.filter { it.albumId == albumId }
            .sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))

    private fun com.vayunmathur.music.data.Music.toWear(): WearTrack =
        WearTrack(id = id, title = title, artist = artist, album = album, durationMs = duration)
}
