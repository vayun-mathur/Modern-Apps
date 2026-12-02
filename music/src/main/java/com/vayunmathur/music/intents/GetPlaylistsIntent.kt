package com.vayunmathur.music.intents

import com.vayunmathur.library.intents.music.MAX_MUSIC_PLAYLISTS
import com.vayunmathur.library.intents.music.MusicPlaylistsQuery
import com.vayunmathur.library.intents.music.PlaylistSummaryData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

private const val PLAYLIST_NAME_CHARS = 80

/** Intent contract for the playlist list (`music_get_playlists`): names + counts only. */
@OptIn(InternalSerializationApi::class)
class GetPlaylistsIntent :
    AssistantIntent<MusicPlaylistsQuery, List<PlaylistSummaryData>>(
        serializer<MusicPlaylistsQuery>(),
        serializer<List<PlaylistSummaryData>>(),
    ) {

    override suspend fun performCalculation(input: MusicPlaylistsQuery): List<PlaylistSummaryData> {
        val repo = MusicRepository.get(this)
        val playlists = repo.getAllPlaylists()
        val counts = playlists.associate { it.id to repo.getFromRight(it.id, TYPE_MUSIC_PLAYLIST).size }
        return playlistSummaries(playlists, counts, input.query, input.limit)
    }
}

/** Pure playlist-list shaping: name filter, provider cap, 80-char names. */
internal fun playlistSummaries(
    playlists: List<Playlist>,
    counts: Map<Long, Int>,
    query: String,
    limit: Int,
): List<PlaylistSummaryData> {
    val needle = query.trim().lowercase()
    return playlists
        .filter { needle.isEmpty() || it.name.lowercase().contains(needle) }
        .take(limit.coerceIn(1, MAX_MUSIC_PLAYLISTS))
        .map { PlaylistSummaryData(it.id, it.name.take(PLAYLIST_NAME_CHARS), counts[it.id] ?: 0) }
}
