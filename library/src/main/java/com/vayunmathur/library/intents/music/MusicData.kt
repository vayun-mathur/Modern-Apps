package com.vayunmathur.library.intents.music

import kotlinx.serialization.Serializable

/** Max playlists one `music_get_playlists` call may return (provider-enforced). */
const val MAX_MUSIC_PLAYLISTS = 10

/** Max track titles one `music_get_playlist_tracks` call may return (provider-enforced). */
const val MAX_PLAYLIST_TRACK_TITLES = 10

/** Max total hits one `search_music` call may return across all kinds (provider-enforced). */
const val MAX_MUSIC_SEARCH_RESULTS = 20

/** Serializable music search hit (id, name, kind) returned over AssistantIntent. */
@Serializable
data class MusicSearchResult(val id: Long, val name: String, val type: String)

/** Serializable request to play a music item by id and kind. */
@Serializable
data class PlayMusicData(val id: Long, val type: String)

/**
 * Now-playing summary for `music_get_now_playing`. A null [title] means
 * nothing is loaded; text fields are provider-truncated (title 120 chars,
 * artist/album 80 chars); positions are whole seconds.
 */
@Serializable
data class NowPlayingData(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val isPlaying: Boolean = false,
    val positionSec: Long? = null,
    val durationSec: Long? = null,
)

/** One playlist row for `music_get_playlists`: name + count only, never its tracks. */
@Serializable
data class PlaylistSummaryData(val id: Long, val name: String, val trackCount: Int)

/** Query for `music_get_playlists`; [limit] is clamped provider-side to 1..[MAX_MUSIC_PLAYLISTS]. */
@Serializable
data class MusicPlaylistsQuery(val query: String = "", val limit: Int = MAX_MUSIC_PLAYLISTS)

/** Query for `music_get_playlist_tracks`; [limit] is clamped provider-side to 1..[MAX_PLAYLIST_TRACK_TITLES]. */
@Serializable
data class PlaylistTracksQuery(
    val playlistId: Long,
    val query: String = "",
    val limit: Int = MAX_PLAYLIST_TRACK_TITLES,
)

/**
 * Track titles of one playlist for `music_get_playlist_tracks`. [trackCount]
 * is the playlist's full size; [titles] is the query-capped window (at most
 * [MAX_PLAYLIST_TRACK_TITLES] titles, 120 chars each). Titles only — no ids,
 * uris or full track dumps.
 */
@Serializable
data class PlaylistTracksData(
    val playlistId: Long,
    val playlistName: String,
    val trackCount: Int,
    val titles: List<String>,
)
