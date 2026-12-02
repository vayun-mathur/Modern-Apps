package com.vayunmathur.music.intents

import com.vayunmathur.library.intents.music.MAX_PLAYLIST_TRACK_TITLES
import com.vayunmathur.library.intents.music.PlaylistTracksData
import com.vayunmathur.library.intents.music.PlaylistTracksQuery
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import com.vayunmathur.music.platform.playlistSongsInOrder
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

private const val TRACK_TITLE_CHARS = 120
private const val PLAYLIST_NAME_CHARS = 80

/** Intent contract for one playlist's track titles (`music_get_playlist_tracks`). */
@OptIn(InternalSerializationApi::class)
class GetPlaylistTracksIntent :
    AssistantIntent<PlaylistTracksQuery, PlaylistTracksData>(
        serializer<PlaylistTracksQuery>(),
        serializer<PlaylistTracksData>(),
    ) {

    override suspend fun performCalculation(input: PlaylistTracksQuery): PlaylistTracksData {
        val repo = MusicRepository.get(this)
        val playlist = repo.getAllPlaylists().firstOrNull { it.id == input.playlistId }
            ?: return PlaylistTracksData(input.playlistId, "", 0, emptyList())
        val memberIds = repo.getFromRight(input.playlistId, TYPE_MUSIC_PLAYLIST)
        val songs = playlistSongsInOrder(repo.getAllMusic(), memberIds)
        return playlistTracks(input.playlistId, playlist.name, songs, input.query, input.limit)
    }
}

/** Pure track-title shaping: stored order, title filter, provider cap, 120-char titles. */
internal fun playlistTracks(
    playlistId: Long,
    playlistName: String,
    songsInOrder: List<Music>,
    query: String,
    limit: Int,
): PlaylistTracksData {
    val needle = query.trim().lowercase()
    val titles = songsInOrder
        .filter { needle.isEmpty() || it.title.lowercase().contains(needle) }
        .take(limit.coerceIn(1, MAX_PLAYLIST_TRACK_TITLES))
        .map { it.title.take(TRACK_TITLE_CHARS) }
    return PlaylistTracksData(
        playlistId = playlistId,
        playlistName = playlistName.take(PLAYLIST_NAME_CHARS),
        trackCount = songsInOrder.size,
        titles = titles,
    )
}
