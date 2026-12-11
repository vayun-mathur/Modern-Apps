package com.vayunmathur.music.sync

import androidx.media3.common.Player
import com.vayunmathur.library.wearlink.music.WearAlbum
import com.vayunmathur.library.wearlink.music.WearArtist
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaylist
import com.vayunmathur.library.wearlink.music.WearTrack
import com.vayunmathur.library.wearlink.music.capWearTrack
import com.vayunmathur.library.wearlink.music.effectiveWearPageCursor
import com.vayunmathur.library.wearlink.music.paginateWearPage
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import com.vayunmathur.music.platform.PlaybackSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal data class PlaybackOpPayload(
    val op: WearMusicOp,
    val player: Player,
    val controller: WearPlaybackController,
    val allTracks: List<Music>,
    val byId: Map<Long, Music>,
    val albumName: String,
    val artistName: String,
    val playlistTracks: List<Music>,
    val playlistName: String,
)

internal suspend fun dispatchWearPlaybackOp(
    payload: PlaybackOpPayload,
    mainDispatcher: CoroutineDispatcher,
) = withContext(mainDispatcher) {
    if (dispatchWearTransportOp(payload.op, payload.player, payload.controller)) return@withContext
    dispatchWearQueueOp(payload)
}

private fun dispatchWearTransportOp(
    op: WearMusicOp,
    player: Player,
    controller: WearPlaybackController,
): Boolean =
    when (op.kind) {
        WearOpKind.TOGGLE_PLAY_PAUSE -> {
            controller.togglePlayPause()
            true
        }
        WearOpKind.SEEK -> {
            val duration = player.duration
            val target =
                op.positionMs
                    .coerceAtLeast(0L)
                    .let { pos -> if (duration > 0L) pos.coerceAtMost(duration) else pos }
            controller.seekTo(target)
            true
        }
        WearOpKind.SKIP_NEXT -> {
            controller.skipNext()
            true
        }
        WearOpKind.SKIP_PREVIOUS -> {
            controller.skipPrevious()
            true
        }
        WearOpKind.TOGGLE_SHUFFLE -> {
            controller.toggleShuffle()
            true
        }
        WearOpKind.CYCLE_REPEAT -> {
            controller.toggleRepeat()
            true
        }
        else -> false
    }

private fun dispatchWearQueueOp(payload: PlaybackOpPayload) {
    val op = payload.op
    val controller = payload.controller
    when (op.kind) {
        WearOpKind.PLAY_TRACKS -> {
            val (tracks, startIndex) = WearMusicSync.resolvePlayTracks(op.trackIds, op.startIndex, payload.byId)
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
            val tracks = op.trackIds.mapNotNull { payload.byId[it] }
            if (tracks.isNotEmpty()) {
                controller.playShuffled(
                    tracks,
                    sourceId = op.sourceId.ifBlank { null },
                    sourceName = op.sourceName.ifBlank { null },
                )
            }
        }
        WearOpKind.PLAY_ALBUM ->
            playWearEntityQueue(
                controller,
                WearMusicSync.wearAlbumTracks(payload.allTracks, op.entityId),
                PlaybackSource.Album(op.entityId).id,
                payload.albumName,
            )
        WearOpKind.PLAY_ARTIST ->
            playWearEntityQueue(
                controller,
                payload.allTracks.filter { it.artistId == op.entityId },
                PlaybackSource.Artist(op.entityId).id,
                payload.artistName,
            )
        WearOpKind.PLAY_PLAYLIST ->
            playWearEntityQueue(
                controller,
                payload.playlistTracks,
                PlaybackSource.Playlist(op.entityId).id,
                payload.playlistName,
            )
        else -> Unit
    }
}

private fun playWearEntityQueue(
    controller: WearPlaybackController,
    tracks: List<Music>,
    sourceId: String,
    sourceName: String,
) {
    if (tracks.isNotEmpty()) {
        controller.playSong(tracks, 0, sourceId = sourceId, sourceName = sourceName.ifBlank { null })
    }
}

internal suspend fun buildWearLibraryPage(
    repo: MusicRepository,
    request: WearPageRequest,
    gen: Long,
): WearPageSnapshot {
    val allTracks = repo.getAllMusic()
    return when (request.page.key) {
        WearPageKey.HOME, WearPageKey.TRACKS -> buildWearTracksPage(request, gen, allTracks)
        WearPageKey.ALBUMS -> buildWearAlbumsPage(repo, request, gen, allTracks)
        WearPageKey.ARTISTS -> buildWearArtistsPage(repo, request, gen, allTracks)
        WearPageKey.PLAYLISTS -> buildWearPlaylistsPage(repo, request, gen, allTracks)
        WearPageKey.ALBUM_DETAIL ->
            buildWearTracksPage(request, gen, WearMusicSync.wearAlbumTracks(allTracks, request.page.entityId))
        WearPageKey.ARTIST_DETAIL ->
            buildWearTracksPage(request, gen, allTracks.filter { it.artistId == request.page.entityId })
        WearPageKey.PLAYLIST_DETAIL -> buildWearPlaylistDetailPage(repo, request, gen, allTracks)
        WearPageKey.SEARCH -> buildWearSearchPage(request, gen, allTracks)
        WearPageKey.QUEUE, WearPageKey.NOW_PLAYING, WearPageKey.SETTINGS ->
            WearPageSnapshot(request.page, gen, totalCount = 0)
    }
}

private fun buildWearTracksPage(
    request: WearPageRequest,
    gen: Long,
    tracks: List<Music>,
): WearPageSnapshot {
    val wearTracks =
        tracks.map {
            WearTrack(id = it.id, title = it.title, artist = it.artist, album = it.album, durationMs = it.duration)
        }
    val (slice, next) = paginateWearPage(wearTracks, request.cursor)
    return WearPageSnapshot(
        page = request.page,
        generation = gen,
        tracks = slice.map(::capWearTrack),
        nextCursor = next,
        totalCount = tracks.size,
        cursor = effectiveWearPageCursor(tracks.size, request.cursor),
    )
}

private suspend fun buildWearAlbumsPage(
    repo: MusicRepository,
    request: WearPageRequest,
    gen: Long,
    allTracks: List<Music>,
): WearPageSnapshot {
    val albums = repo.getAllAlbums()
    val tracksByAlbum = allTracks.groupBy { it.albumId }
    val wearAlbums =
        albums.map { album ->
            val albumTracks = tracksByAlbum[album.id].orEmpty()
            WearAlbum(
                id = album.id,
                name = album.name.take(WearMusicProtocol.MAX_NAME_CHARS),
                artistName = WearMusicSync.wearAlbumArtistName(albumTracks).take(WearMusicProtocol.MAX_NAME_CHARS),
                trackCount = albumTracks.size,
            )
        }
    val (slice, next) = paginateWearPage(wearAlbums, request.cursor)
    return WearPageSnapshot(
        page = request.page,
        generation = gen,
        albums = slice,
        nextCursor = next,
        totalCount = wearAlbums.size,
        cursor = effectiveWearPageCursor(wearAlbums.size, request.cursor),
    )
}

private suspend fun buildWearArtistsPage(
    repo: MusicRepository,
    request: WearPageRequest,
    gen: Long,
    allTracks: List<Music>,
): WearPageSnapshot {
    val artists = repo.getAllArtists()
    val albumCountsByArtist =
        allTracks
            .groupBy { it.artistId }
            .mapValues { (_, songs) -> songs.map { it.albumId }.distinct().size }
    val wearArtists =
        artists.map { artist ->
            WearArtist(
                id = artist.id,
                name = artist.name.take(WearMusicProtocol.MAX_NAME_CHARS),
                albumCount = albumCountsByArtist[artist.id] ?: 0,
            )
        }
    val (slice, next) = paginateWearPage(wearArtists, request.cursor)
    return WearPageSnapshot(
        page = request.page,
        generation = gen,
        artists = slice,
        nextCursor = next,
        totalCount = wearArtists.size,
        cursor = effectiveWearPageCursor(wearArtists.size, request.cursor),
    )
}

private suspend fun buildWearPlaylistsPage(
    repo: MusicRepository,
    request: WearPageRequest,
    gen: Long,
    allTracks: List<Music>,
): WearPageSnapshot {
    val playlists = repo.getAllPlaylists()
    val liveTrackIds = allTracks.mapTo(HashSet()) { it.id }
    val wearPlaylists =
        playlists.map { playlist ->
            WearPlaylist(
                id = playlist.id,
                name = playlist.name.take(WearMusicProtocol.MAX_NAME_CHARS),
                trackCount = repo.getFromRight(playlist.id, TYPE_MUSIC_PLAYLIST).count { it in liveTrackIds },
            )
        }
    val (slice, next) = paginateWearPage(wearPlaylists, request.cursor)
    return WearPageSnapshot(
        page = request.page,
        generation = gen,
        playlists = slice,
        nextCursor = next,
        totalCount = wearPlaylists.size,
        cursor = effectiveWearPageCursor(wearPlaylists.size, request.cursor),
    )
}

private suspend fun buildWearPlaylistDetailPage(
    repo: MusicRepository,
    request: WearPageRequest,
    gen: Long,
    allTracks: List<Music>,
): WearPageSnapshot {
    val ids = repo.getFromRight(request.page.entityId, TYPE_MUSIC_PLAYLIST)
    val byId = allTracks.associateBy { it.id }
    return buildWearTracksPage(request, gen, ids.mapNotNull { byId[it] })
}

private fun buildWearSearchPage(
    request: WearPageRequest,
    gen: Long,
    allTracks: List<Music>,
): WearPageSnapshot {
    val q = request.page.query.lowercase()
    val matches =
        allTracks.filter {
            q.isEmpty() ||
                it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    return buildWearTracksPage(request, gen, matches)
}
