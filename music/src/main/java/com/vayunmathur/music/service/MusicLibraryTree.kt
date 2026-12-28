package com.vayunmathur.music.service

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.ManyManyMatching
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import com.vayunmathur.music.platform.playlistSongsInOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Read-only, in-memory projection of the music library used to serve the
 * Android Auto (media) browse tree from [PlaybackService].
 *
 * Delegates [MediaItem] construction to [MusicLibraryMediaItems] so standard
 * Android Auto `MediaConstants` extras, download status, group titles, and
 * cover artwork URIs/bytes stay uniform across browse, search, and playback.
 */
class MusicLibraryTree(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val repo = MusicRepository.get(appContext)
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @Volatile private var songs: List<Music> = emptyList()

    @Volatile private var albums: List<Album> = emptyList()

    @Volatile private var artists: List<Artist> = emptyList()

    @Volatile private var playlists: List<Playlist> = emptyList()

    @Volatile private var matchings: List<ManyManyMatching> = emptyList()

    @Volatile private var albumArt: Map<Long, String> = emptyMap()

    @Volatile private var favoriteSongIds: Set<Long> = emptySet()

    private val recent = ArrayDeque<Long>()

    /** Invoked (on a background thread) whenever the snapshot changes. */
    var onLibraryChanged: (() -> Unit)? = null

    init {
        scope.launch {
            combine(
                repo.music,
                repo.albums,
                repo.artists,
                repo.playlists,
                repo.matchings,
            ) { m, al, ar, pl, mt -> MusicLibrarySnapshot(m, al, ar, pl, mt) }
                .catch { error ->
                    Log.error("MusicLibraryTree", "Library snapshot observation failed", error)
                }.collect { snap ->
                    songs = snap.songs
                    albums = snap.albums
                    artists = snap.artists
                    playlists = snap.playlists
                    matchings = snap.matchings
                    albumArt = snap.albums.associate { it.id to it.uri }
                    syncFavoritesFromPlaylists(snap.playlists, snap.matchings)
                    onLibraryChanged?.invoke()
                }
        }
    }

    fun release() = scope.cancel()

    /** Shared constants for [MusicLibraryTree] browse IDs and section group titles. */
    companion object {
        const val ROOT = "root"
        const val TAB_PLAYLISTS = "tab_playlists"
        const val TAB_ALBUMS = "tab_albums"
        const val TAB_ARTISTS = "tab_artists"
        const val TAB_SONGS = "tab_songs"
        const val TAB_RECENT = "tab_recent"

        const val GROUP_PLAYLISTS = "Playlists"
        const val GROUP_ALBUMS = "Albums"
        const val GROUP_ARTISTS = "Artists"
        const val GROUP_ALL_SONGS = "All Songs"
        const val GROUP_RECENTLY_PLAYED = "Recently Played"

        internal const val PREFIX_PLAYLIST = "playlist_"
        internal const val PREFIX_ALBUM = "album_"
        internal const val PREFIX_ARTIST = "artist_"

        private const val FAVORITES_PLAYLIST_NAME = "Favorites"
        private const val RECENT_LIMIT = 50
        private const val COLLAGE_ART_LIMIT = 4

        private val TAB_IDS = listOf(TAB_PLAYLISTS, TAB_ALBUMS, TAB_ARTISTS, TAB_SONGS, TAB_RECENT)
    }

    /** Parent ids whose child lists AA should be told to refresh on data change. */
    fun refreshableParents(): List<String> = listOf(ROOT) + TAB_IDS

    fun childCount(parentId: String): Int = children(parentId).size

    fun rootItem(): MediaItem = MusicLibraryMediaItems.rootItem()

    fun children(parentId: String): List<MediaItem> = tabChildren(parentId) ?: nodeChildren(parentId)

    private fun tabChildren(parentId: String): List<MediaItem>? =
        when (parentId) {
            ROOT -> MusicLibraryMediaItems.rootTabs()
            TAB_PLAYLISTS -> playlists.sortedBy { it.name.lowercase() }.map(::playlistNode)
            TAB_ALBUMS -> albums.sortedBy { it.name.lowercase() }.map(::albumNode)
            TAB_ARTISTS -> artists.sortedBy { it.name.lowercase() }.map(::artistNode)
            TAB_SONGS -> songs.sortedBy { it.title.lowercase() }.map { songItem(it, GROUP_ALL_SONGS) }
            TAB_RECENT -> recentSongs().map { songItem(it, GROUP_RECENTLY_PLAYED) }
            else -> null
        }

    private fun nodeChildren(parentId: String): List<MediaItem> =
        when {
            parentId.startsWith(PREFIX_PLAYLIST) ->
                parentId
                    .removePrefix(PREFIX_PLAYLIST)
                    .toLongOrNull()
                    ?.let(::songsInPlaylist)
                    .orEmpty()
                    .map { songItem(it) }
            parentId.startsWith(PREFIX_ALBUM) ->
                parentId
                    .removePrefix(PREFIX_ALBUM)
                    .toLongOrNull()
                    ?.let { id -> songsSortedForAlbum(songs.filter { it.albumId == id }) }
                    .orEmpty()
                    .map { songItem(it) }
            parentId.startsWith(PREFIX_ARTIST) ->
                parentId
                    .removePrefix(PREFIX_ARTIST)
                    .toLongOrNull()
                    ?.let { id -> songs.filter { it.artistId == id }.sortedBy { it.title.lowercase() } }
                    .orEmpty()
                    .map { songItem(it) }
            else -> emptyList()
        }

    /** Resolve any browse mediaId (tab, node, or song) to a display [MediaItem]. */
    fun item(mediaId: String): MediaItem? =
        when {
            mediaId == ROOT -> rootItem()
            mediaId in TAB_IDS -> MusicLibraryMediaItems.rootTabs().firstOrNull { it.mediaId == mediaId }
            mediaId.startsWith(PREFIX_PLAYLIST) ->
                mediaId
                    .removePrefix(PREFIX_PLAYLIST)
                    .toLongOrNull()
                    ?.let { id -> playlists.firstOrNull { it.id == id } }
                    ?.let(::playlistNode)
            mediaId.startsWith(PREFIX_ALBUM) ->
                mediaId
                    .removePrefix(PREFIX_ALBUM)
                    .toLongOrNull()
                    ?.let { id -> albums.firstOrNull { it.id == id } }
                    ?.let(::albumNode)
            mediaId.startsWith(PREFIX_ARTIST) ->
                mediaId
                    .removePrefix(PREFIX_ARTIST)
                    .toLongOrNull()
                    ?.let { id -> artists.firstOrNull { it.id == id } }
                    ?.let(::artistNode)
            else -> songById(mediaId.toLongOrNull())?.let { songItem(it) }
        }

    /** Returns up to 4 distinct cover art URIs for [mediaId] (for playlist collage thumbnails). */
    fun artworkUrisForNode(mediaId: String): List<Uri> =
        when {
            mediaId.startsWith(PREFIX_PLAYLIST) -> {
                val id = mediaId.removePrefix(PREFIX_PLAYLIST).toLongOrNull() ?: return emptyList()
                songsInPlaylist(id).map(::artworkFor).distinct().take(COLLAGE_ART_LIMIT)
            }
            mediaId.startsWith(PREFIX_ALBUM) -> {
                val id = mediaId.removePrefix(PREFIX_ALBUM).toLongOrNull() ?: return emptyList()
                listOfNotNull(
                    albums
                        .firstOrNull { it.id == id }
                        ?.uri
                        ?.takeIf { it.isNotBlank() }
                        ?.toUri(),
                )
            }
            mediaId.startsWith(PREFIX_ARTIST) -> {
                val id = mediaId.removePrefix(PREFIX_ARTIST).toLongOrNull() ?: return emptyList()
                listOfNotNull(songs.firstOrNull { it.artistId == id }?.let(::artworkFor))
            }
            else -> listOfNotNull(songById(mediaId.toLongOrNull())?.let(::artworkFor))
        }

    /** True when [mediaId] is marked as a favorite track. */
    fun isFavorite(mediaId: String?): Boolean = mediaId?.toLongOrNull()?.let { it in favoriteSongIds } == true

    /** Toggles favorite status for [mediaId] in memory and mirrors it to the "Favorites" playlist. */
    fun toggleFavorite(mediaId: String?): Boolean {
        val id = mediaId?.toLongOrNull() ?: return false
        val added =
            if (id in favoriteSongIds) {
                favoriteSongIds = favoriteSongIds - id
                false
            } else {
                favoriteSongIds = favoriteSongIds + id
                true
            }
        scope.launch {
            runCatching {
                val existing =
                    repo.getAllPlaylists().firstOrNull {
                        it.name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true)
                    }
                val playlistId =
                    existing?.id ?: if (added) {
                        repo.upsertPlaylist(Playlist(name = FAVORITES_PLAYLIST_NAME))
                    } else {
                        return@runCatching
                    }
                if (added) {
                    repo.upsertMatching(ManyManyMatching(id, playlistId, TYPE_MUSIC_PLAYLIST))
                } else {
                    repo.deleteMatch(id, playlistId, TYPE_MUSIC_PLAYLIST)
                }
            }.onFailure { error ->
                Log.status("MusicLibraryTree", "Could not persist favorite toggle", error)
            }
        }
        return added
    }

    /** Turn a browse [MediaItem] into a fully playable item with URI, artwork bytes, and download status. */
    fun resolveForPlayback(mediaId: String): MediaItem? = songById(mediaId.toLongOrNull())?.let(::playableItem)

    /** Voice "play X": best-effort mapping of a free-text query to a playable queue. */
    fun searchPlayableSongs(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val byTitle = songs.filter { it.title.contains(q, ignoreCase = true) }
        if (byTitle.isNotEmpty()) return byTitle.sortedBy { it.title.lowercase() }.map(::playableItem)

        albums.firstOrNull { it.name.equals(q, true) || it.name.contains(q, true) }?.let { al ->
            val inAlbum = songsSortedForAlbum(songs.filter { it.albumId == al.id })
            if (inAlbum.isNotEmpty()) return inAlbum.map(::playableItem)
        }
        artists.firstOrNull { it.name.equals(q, true) || it.name.contains(q, true) }?.let { ar ->
            val byArtist = songs.filter { it.artistId == ar.id }.sortedBy { it.title.lowercase() }
            if (byArtist.isNotEmpty()) return byArtist.map(::playableItem)
        }
        playlists.firstOrNull { it.name.equals(q, true) || it.name.contains(q, true) }?.let { pl ->
            val inPlaylist = songsInPlaylist(pl.id)
            if (inPlaylist.isNotEmpty()) return inPlaylist.map(::playableItem)
        }
        return emptyList()
    }

    /** Mixed results for the car's search UI (songs playable, groups browsable). */
    fun searchResults(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val songHits =
            songs
                .filter {
                    it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
                }.sortedBy { it.title.lowercase() }
                .map { songItem(it, GROUP_ALL_SONGS) }
        val albumHits = albums.filter { it.name.contains(q, true) }.map(::albumNode)
        val artistHits = artists.filter { it.name.contains(q, true) }.map(::artistNode)
        val playlistHits = playlists.filter { it.name.contains(q, true) }.map(::playlistNode)
        return songHits + albumHits + artistHits + playlistHits
    }

    /** Record played song ids so the "Recently played" node reflects car playback. */
    fun markPlayed(mediaIds: List<String>) {
        val ids = mediaIds.mapNotNull { it.toLongOrNull() }
        if (ids.isEmpty()) return
        synchronized(recent) {
            ids.forEach { id ->
                recent.remove(id)
                recent.addFirst(id)
            }
            while (recent.size > RECENT_LIMIT) recent.removeLast()
        }
        onLibraryChanged?.invoke()
    }

    private fun syncFavoritesFromPlaylists(
        currentPlaylists: List<Playlist>,
        currentMatchings: List<ManyManyMatching>,
    ) {
        val favPlaylist =
            currentPlaylists.firstOrNull {
                it.name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true)
            } ?: return
        favoriteSongIds =
            currentMatchings
                .filter { it.type == TYPE_MUSIC_PLAYLIST && it.rightID == favPlaylist.id }
                .mapTo(mutableSetOf()) { it.leftID }
    }

    private fun songById(id: Long?): Music? = id?.let { i -> songs.firstOrNull { it.id == i } }

    private fun recentSongs(): List<Music> =
        synchronized(recent) { recent.toList() }
            .mapNotNull { id -> songs.firstOrNull { it.id == id } }

    private fun songsInPlaylist(playlistId: Long): List<Music> =
        playlistSongsInOrder(
            songs,
            matchings.filter { it.type == TYPE_MUSIC_PLAYLIST && it.rightID == playlistId }.map { it.leftID },
        )

    private fun artworkFor(song: Music): Uri = (albumArt[song.albumId]?.takeIf { it.isNotBlank() } ?: song.uri).toUri()

    private fun playlistNode(p: Playlist): MediaItem =
        MusicLibraryMediaItems.playlistNode(appContext, p, songsInPlaylist(p.id), ::artworkFor)

    private fun albumNode(a: Album): MediaItem =
        MusicLibraryMediaItems.albumNode(appContext, a, songs.filter { it.albumId == a.id })

    private fun artistNode(a: Artist): MediaItem =
        MusicLibraryMediaItems.artistNode(appContext, a, songs.firstOrNull { it.artistId == a.id }, ::artworkFor)

    private fun songItem(
        song: Music,
        groupTitle: String? = null,
    ): MediaItem =
        MusicLibraryMediaItems.songItem(appContext, song, artworkFor(song), song.id in favoriteSongIds, groupTitle)

    private fun playableItem(song: Music): MediaItem =
        MusicLibraryMediaItems.playableItem(appContext, song, artworkFor(song), song.id in favoriteSongIds)
}
