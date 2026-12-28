package com.vayunmathur.music.service

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.vayunmathur.music.data.Album
import com.vayunmathur.music.data.Artist
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.Playlist

/**
 * Pure Media3 [MediaItem] builders for [MusicLibraryTree].
 *
 * Encodes Android Auto `MediaConstants` content-style hints (grid for Albums,
 * Playlists, and Artists; list for Songs and Recently Played), section group
 * titles, `STATUS_DOWNLOADED` for local files, and cover artwork URIs / bytes.
 */
internal object MusicLibraryMediaItems {
    @OptIn(UnstableApi::class)
    fun rootItem(): MediaItem =
        browsable(
            mediaId = MusicLibraryTree.ROOT,
            title = "Music",
            mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        )

    @OptIn(UnstableApi::class)
    fun rootTabs(): List<MediaItem> =
        listOf(
            browsable(
                mediaId = MusicLibraryTree.TAB_PLAYLISTS,
                title = "Playlists",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM,
                groupTitle = MusicLibraryTree.GROUP_PLAYLISTS,
            ),
            browsable(
                mediaId = MusicLibraryTree.TAB_ALBUMS,
                title = "Albums",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
                browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM,
                groupTitle = MusicLibraryTree.GROUP_ALBUMS,
            ),
            browsable(
                mediaId = MusicLibraryTree.TAB_ARTISTS,
                title = "Artists",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
                browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM,
                groupTitle = MusicLibraryTree.GROUP_ARTISTS,
            ),
            browsable(
                mediaId = MusicLibraryTree.TAB_SONGS,
                title = "Songs",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM,
                groupTitle = MusicLibraryTree.GROUP_ALL_SONGS,
            ),
            browsable(
                mediaId = MusicLibraryTree.TAB_RECENT,
                title = "Recently played",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM,
                groupTitle = MusicLibraryTree.GROUP_RECENTLY_PLAYED,
            ),
        )

    @OptIn(UnstableApi::class)
    fun playlistNode(
        context: Context,
        playlist: Playlist,
        tracks: List<Music>,
        artworkFor: (Music) -> Uri,
    ): MediaItem {
        val first = tracks.firstOrNull()
        val artUri = first?.let(artworkFor)
        val artBytes = first?.let { MusicCarArtwork.artworkBytesFor(context, it.uri.toUri(), artUri) }
        return browsable(
            mediaId = "${MusicLibraryTree.PREFIX_PLAYLIST}${playlist.id}",
            title = playlist.name,
            mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
            artwork = artUri,
            artworkBytes = artBytes,
            browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            groupTitle = MusicLibraryTree.GROUP_PLAYLISTS,
        )
    }

    @OptIn(UnstableApi::class)
    fun albumNode(
        context: Context,
        album: Album,
        albumTracks: List<Music>,
    ): MediaItem {
        val artUri =
            album.uri.takeIf { it.isNotBlank() }?.toUri()
                ?: albumTracks.firstOrNull()?.uri?.toUri()
        val artBytes = MusicCarArtwork.artworkBytesFor(context, albumTracks.firstOrNull()?.uri?.toUri(), artUri)
        val artistName =
            albumTracks
                .map { it.artist }
                .filter { it.isNotBlank() }
                .distinct()
                .take(2)
                .joinToString(", ")
                .takeIf { it.isNotBlank() }
        return browsable(
            mediaId = "${MusicLibraryTree.PREFIX_ALBUM}${album.id}",
            title = album.name,
            mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
            artist = artistName,
            artwork = artUri,
            artworkBytes = artBytes,
            browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            groupTitle = MusicLibraryTree.GROUP_ALBUMS,
        )
    }

    @OptIn(UnstableApi::class)
    fun artistNode(
        context: Context,
        artist: Artist,
        sampleSong: Music?,
        artworkFor: (Music) -> Uri,
    ): MediaItem {
        val artUri = sampleSong?.let(artworkFor)
        val artBytes = sampleSong?.let { MusicCarArtwork.artworkBytesFor(context, it.uri.toUri(), artUri) }
        return browsable(
            mediaId = "${MusicLibraryTree.PREFIX_ARTIST}${artist.id}",
            title = artist.name,
            mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
            artwork = artUri,
            artworkBytes = artBytes,
            browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            groupTitle = MusicLibraryTree.GROUP_ARTISTS,
        )
    }

    fun songItem(
        context: Context,
        song: Music,
        artworkUri: Uri,
        isFavorite: Boolean,
        groupTitle: String? = null,
    ): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(song.id.toString())
            .setMediaMetadata(songMetadata(context, song, artworkUri, isFavorite, groupTitle, includeArtBytes = false))
            .build()

    fun playableItem(
        context: Context,
        song: Music,
        artworkUri: Uri,
        isFavorite: Boolean,
    ): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(song.id.toString())
            .setUri(song.uri.toUri())
            .setMediaMetadata(
                songMetadata(context, song, artworkUri, isFavorite, groupTitle = null, includeArtBytes = true),
            ).build()

    @OptIn(UnstableApi::class)
    private fun songMetadata(
        context: Context,
        song: Music,
        artworkUri: Uri,
        isFavorite: Boolean,
        groupTitle: String?,
        includeArtBytes: Boolean,
    ): MediaMetadata {
        val artBytes =
            if (includeArtBytes) {
                MusicCarArtwork.artworkBytesFor(context, song.uri.toUri(), artworkUri)
            } else {
                null
            }
        return MediaMetadata
            .Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setArtworkUri(artworkUri)
            .setUserRating(HeartRating(isFavorite))
            .apply {
                if (song.duration > 0L) setDurationMs(song.duration)
                artBytes?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
            }.setExtras(
                MusicCarArtwork.mediaStyleExtras(
                    playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                    groupTitle = groupTitle,
                    downloaded = true,
                ),
            ).build()
    }

    private fun browsable(
        mediaId: String,
        title: String,
        mediaType: Int,
        artist: String? = null,
        artwork: Uri? = null,
        artworkBytes: ByteArray? = null,
        browsableStyle: Int? = null,
        playableStyle: Int? = null,
        singleStyle: Int? = null,
        groupTitle: String? = null,
    ): MediaItem {
        val meta =
            MediaMetadata
                .Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType)
                .apply {
                    artist?.let { setArtist(it) }
                    artwork?.let { setArtworkUri(it) }
                    artworkBytes?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                }.setExtras(
                    MusicCarArtwork.mediaStyleExtras(
                        browsableStyle = browsableStyle,
                        playableStyle = playableStyle,
                        singleStyle = singleStyle,
                        groupTitle = groupTitle,
                    ),
                ).build()
        return MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(meta)
            .build()
    }
}

/** Slices a browse/search result list according to Media3's 0-based [page] and [pageSize]. */
internal fun paginateItems(
    items: List<MediaItem>,
    page: Int,
    pageSize: Int,
): List<MediaItem> {
    if (items.isEmpty() || page < 0 || pageSize <= 0) return emptyList()
    if (page == 0 && pageSize >= items.size) return items
    val fromIndex = page.toLong() * pageSize.toLong()
    if (fromIndex >= items.size) return emptyList()
    val toIndex = minOf(items.size.toLong(), fromIndex + pageSize.toLong()).toInt()
    return items.subList(fromIndex.toInt(), toIndex)
}

internal fun songsSortedForAlbum(items: List<Music>): List<Music> =
    items.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))

internal data class MusicLibrarySnapshot(
    val songs: List<Music>,
    val albums: List<Album>,
    val artists: List<Artist>,
    val playlists: List<Playlist>,
    val matchings: List<com.vayunmathur.library.util.ManyManyMatching>,
)
