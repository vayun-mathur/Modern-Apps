package com.vayunmathur.podcasts.data

import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.RoomDatabase
import com.vayunmathur.library.util.DatabaseMigrations
import com.vayunmathur.podcasts.domain.PlaybackDomain

/** Database file name under `/data/data/com.vayunmathur.podcasts/databases/`. */
const val DB_NAME = "podcasts-db"

/** Download status constants stored on [PodcastEpisode.downloadStatus]. */
object DownloadStatus {
    const val NONE = 0
    const val DOWNLOADING = 1
    const val DOWNLOADED = 2
    const val FAILED = 3
}

/** Media kind constants stored on [QueueItem.itemType] and [Bookmark.mediaType]. */
object MediaKind {
    const val EPISODE = "episode"
    const val AUDIOBOOK = "audiobook"
}

/** A podcast show from the first-party catalog or an explicit private RSS subscription. */
@Entity(
    indices = [
        Index(value = ["subscribed", "title"]),
        Index(value = ["feedUrl"]),
    ],
)
data class PodcastShow(
    @PrimaryKey val id: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val feedUrl: String,
    val catalogId: String? = null,
    val artworkUrl: String? = null,
    val categories: String = "",
    val language: String? = null,
    val subscribed: Boolean = false,
    val subscribedAtMillis: Long = 0L,
    val lastRefreshedMillis: Long = 0L,
    val playbackSpeed: Float = PlaybackDomain.DEFAULT_SPEED,
)

/** A podcast episode with resume position, chapters JSON, and local download state. */
@Entity(
    indices = [
        Index(value = ["showId", "publishedAtMillis"]),
        Index(value = ["publishedAtMillis"]),
        Index(value = ["downloadStatus"]),
    ],
)
data class PodcastEpisode(
    @PrimaryKey val id: String,
    val showId: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val audioMimeType: String = "audio/mpeg",
    val artworkUrl: String? = null,
    val publishedAtMillis: Long = 0L,
    val durationMs: Long = 0L,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val chaptersUrl: String? = null,
    val chaptersJson: String = "[]",
    val positionMs: Long = 0L,
    val played: Boolean = false,
    val downloadStatus: Int = DownloadStatus.NONE,
    val downloadProgress: Int = 0,
    val localFilePath: String? = null,
    val fileSizeBytes: Long = 0L,
)

/** Ordered Up Next queue entry referencing either a podcast episode or a local audiobook. */
@Entity(indices = [Index(value = ["sortOrder"])])
data class QueueItem(
    @PrimaryKey val itemId: String,
    val itemType: String = MediaKind.EPISODE,
    val sortOrder: Int,
    val addedAtMillis: Long = 0L,
)

/** Locally imported audiobook (`.m4b`, `.mp3`, `.ogg`, `.opus`, `.flac`) with chapters and resume state. */
@Entity(indices = [Index(value = ["lastPlayedAtMillis"])])
data class Audiobook(
    @PrimaryKey val id: String,
    val title: String,
    val author: String = "",
    val contentUri: String,
    val mimeType: String = "audio/mp4",
    val coverPath: String? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val playbackSpeed: Float = PlaybackDomain.DEFAULT_SPEED,
    val chaptersJson: String = "[]",
    val fileSizeBytes: Long = 0L,
    val addedAtMillis: Long = 0L,
    val lastPlayedAtMillis: Long = 0L,
    val completed: Boolean = false,
)

/** User-created timestamped bookmark with note on a podcast episode or local audiobook. */
@Entity(indices = [Index(value = ["mediaId", "positionMs"])])
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val mediaId: String,
    val mediaType: String,
    val positionMs: Long,
    val note: String,
    val createdAtMillis: Long,
)

/** Encrypted Room database holding podcast shows, episodes, queue, audiobooks, and bookmarks. */
@Database(
    entities = [
        PodcastShow::class,
        PodcastEpisode::class,
        QueueItem::class,
        Audiobook::class,
        Bookmark::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class PodcastsDatabase : RoomDatabase() {
    abstract fun showDao(): PodcastsShowDao

    abstract fun libraryDao(): PodcastsLibraryDao

    /** Schema migrations for [PodcastsDatabase]. */
    companion object : DatabaseMigrations {
        override val migrations = emptyList<androidx.room3.migration.Migration>()
    }
}
