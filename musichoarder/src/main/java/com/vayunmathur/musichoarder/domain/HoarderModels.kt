package com.vayunmathur.musichoarder.domain

/** Output audio container format supported by the pure-Kotlin lossless taggers. */
enum class AudioFormat(
    val extension: String,
    val mimeType: String,
) {
    M4A("m4a", "audio/mp4"),
    OPUS("opus", "audio/opus"),
    ;

    /** Lookup helpers for [AudioFormat]. */
    companion object {
        fun fromStored(value: String?): AudioFormat =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: M4A
    }
}

/** Folder layout strategy under Android's `Music/` MediaStore root. */
enum class FolderLayout {
    ARTIST_ALBUM,
    ALBUM_ONLY,
    FLAT,
    ;

    /** Lookup helpers for [FolderLayout]. */
    companion object {
        fun fromStored(value: String?): FolderLayout =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: ARTIST_ALBUM
    }
}

/** YouTube Music search category filter. */
enum class SearchScope(
    val params: String,
) {
    SONGS("EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"),
    ALBUMS("EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D"),
    PLAYLISTS("EgeKAQQoAEABagoQAxAEEAkQBRAK"),
    ARTISTS("EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D"),
}

/** Kind of browsable YouTube Music collection. */
enum class CollectionKind {
    ALBUM,
    PLAYLIST,
    ARTIST,
    ;

    /** Lookup helpers for [CollectionKind]. */
    companion object {
        fun fromStored(value: String?): CollectionKind =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: PLAYLIST
    }
}

/** Lifecycle state of a track in the persistent download queue. */
enum class DownloadState {
    QUEUED,
    DOWNLOADING,
    TAGGING,
    DONE,
    FAILED,
    PAUSED,
    ;

    /** Lookup helpers for [DownloadState]. */
    companion object {
        fun fromStored(value: String?): DownloadState =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: QUEUED
    }
}

/** Metadata describing one downloadable music track from YouTube Music. */
data class MusicTrack(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val albumArtist: String = "",
    val album: String = "",
    val trackNumber: Int = 0,
    val trackTotal: Int = 0,
    val discNumber: Int = 0,
    val discTotal: Int = 0,
    val year: String = "",
    val genre: String = "",
    val durationSeconds: Int = 0,
    val thumbnailUrl: String = "",
    val lyrics: String = "",
)

/** A browsable album, playlist, or artist page containing tracks and optional pagination. */
data class MusicCollection(
    val browseId: String,
    val playlistId: String = "",
    val title: String,
    val subtitle: String = "",
    val artist: String = "",
    val year: String = "",
    val kind: CollectionKind = CollectionKind.PLAYLIST,
    val thumbnailUrl: String = "",
    val tracks: List<MusicTrack> = emptyList(),
    val continuationToken: String? = null,
)

/** Paginated continuation response for an album, playlist, or search result page. */
data class TrackContinuationPage(
    val tracks: List<MusicTrack>,
    val nextContinuationToken: String?,
)

/** One search result entry returned by YouTube Music `WEB_REMIX` search. */
sealed interface SearchResultItem {
    val id: String
    val title: String
    val subtitle: String
    val thumbnailUrl: String

    /** A playable song search result. */
    data class Song(
        val track: MusicTrack,
    ) : SearchResultItem {
        override val id: String get() = track.videoId
        override val title: String get() = track.title
        override val subtitle: String
            get() = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")
        override val thumbnailUrl: String get() = track.thumbnailUrl
    }

    /** An album search result. */
    data class Album(
        val browseId: String,
        val playlistId: String,
        override val title: String,
        val artist: String,
        val year: String,
        override val thumbnailUrl: String,
    ) : SearchResultItem {
        override val id: String get() = browseId
        override val subtitle: String
            get() = listOf(artist, year).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** A playlist search result. */
    data class Playlist(
        val browseId: String,
        val playlistId: String,
        override val title: String,
        val author: String,
        val trackCountText: String,
        override val thumbnailUrl: String,
    ) : SearchResultItem {
        override val id: String get() = browseId
        override val subtitle: String
            get() = listOf(author, trackCountText).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** An artist search result. */
    data class Artist(
        val browseId: String,
        override val title: String,
        override val subtitle: String,
        override val thumbnailUrl: String,
    ) : SearchResultItem {
        override val id: String get() = browseId
    }
}

/** Search result page returned by YouTube Music. */
data class SearchPageResult(
    val items: List<SearchResultItem>,
    val continuationToken: String? = null,
)

/** Metadata tags written losslessly into `.m4a` (`ilst`) or `.opus` (`OpusTags`). */
data class AudioTags(
    val title: String,
    val artist: String = "",
    val albumArtist: String = "",
    val album: String = "",
    val trackNumber: Int = 0,
    val trackTotal: Int = 0,
    val discNumber: Int = 0,
    val discTotal: Int = 0,
    val year: String = "",
    val genre: String = "",
    val lyrics: String = "",
    val comment: String = "",
    val coverArt: ByteArray? = null,
    val coverMimeType: String = "image/jpeg",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioTags) return false
        return textFieldsEqual(other) &&
            numericFieldsEqual(other) &&
            coverMimeType == other.coverMimeType &&
            coverArt.contentEquals(other.coverArt)
    }

    private fun textFieldsEqual(other: AudioTags): Boolean =
        title == other.title &&
            artist == other.artist &&
            albumArtist == other.albumArtist &&
            album == other.album &&
            year == other.year &&
            genre == other.genre &&
            lyrics == other.lyrics &&
            comment == other.comment

    private fun numericFieldsEqual(other: AudioTags): Boolean =
        trackNumber == other.trackNumber &&
            trackTotal == other.trackTotal &&
            discNumber == other.discNumber &&
            discTotal == other.discTotal

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + albumArtist.hashCode()
        result = 31 * result + album.hashCode()
        result = 31 * result + trackNumber
        result = 31 * result + trackTotal
        result = 31 * result + discNumber
        result = 31 * result + discTotal
        result = 31 * result + year.hashCode()
        result = 31 * result + genre.hashCode()
        result = 31 * result + lyrics.hashCode()
        result = 31 * result + comment.hashCode()
        result = 31 * result + coverMimeType.hashCode()
        result = 31 * result + (coverArt?.contentHashCode() ?: 0)
        return result
    }
}

/** Direct adaptive audio stream candidate resolved from InnerTube `player`. */
data class StreamCandidate(
    val url: String,
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    val contentLength: Long,
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val isDrc: Boolean = false,
) {
    val isM4a: Boolean
        get() = mimeType.contains("audio/mp4", ignoreCase = true) || itag in M4A_ITAGS

    val isOpus: Boolean
        get() = mimeType.contains("opus", ignoreCase = true) || itag in OPUS_ITAGS

    /** Standard YouTube audio-only itag sets. */
    companion object {
        val M4A_ITAGS: Set<Int> = setOf(141, 140, 139, 256, 258)
        val OPUS_ITAGS: Set<Int> = setOf(251, 250, 249, 774)
    }
}

/** Resolved player payload containing the chosen audio stream and fallback video metadata. */
data class ResolvedAudioStream(
    val stream: StreamCandidate,
    val fallbackTitle: String = "",
    val fallbackArtist: String = "",
    val fallbackDurationSeconds: Int = 0,
    val fallbackThumbnailUrl: String = "",
    val clientLabel: String = "",
)

/** Normalized artwork URL plus whether it requires square center-cropping. */
data class NormalizedArtwork(
    val url: String,
    val needsSquareCrop: Boolean,
)

/** User-configurable MusicHoarder settings snapshot. */
data class HoarderSettings(
    val preferredFormat: AudioFormat = AudioFormat.M4A,
    val maxConcurrency: Int = DEFAULT_CONCURRENCY,
    val folderLayout: FolderLayout = FolderLayout.ARTIST_ALBUM,
    val embedCoverArt: Boolean = true,
    val embedLyrics: Boolean = true,
    val skipDuplicates: Boolean = true,
) {
    /** Concurrency bounds. */
    companion object {
        const val MIN_CONCURRENCY = 1
        const val MAX_CONCURRENCY = 6
        const val DEFAULT_CONCURRENCY = 4
    }
}
