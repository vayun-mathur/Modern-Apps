package com.vayunmathur.musichoarder.data

import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.RoomDatabase
import com.vayunmathur.library.util.DatabaseMigrations
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.AudioTags
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.domain.MusicTrack

/** Room database filename under `/data/data/com.vayunmathur.musichoarder/databases/`. */
const val DB_NAME = "musichoarder-db"

/** Persistent download queue & completed hoard history row. */
@Entity(
    tableName = "queue_tracks",
    indices = [
        Index(value = ["status", "addedAtMillis"]),
        Index(value = ["completedAtMillis"]),
    ],
)
data class QueueTrackEntity(
    @PrimaryKey val videoId: String,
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
    val format: String = AudioFormat.M4A.name,
    val status: String = DownloadState.QUEUED.name,
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String = "",
    val mediaStoreUri: String = "",
    val relativePath: String = "",
    val fileName: String = "",
    val addedAtMillis: Long = 0L,
    val completedAtMillis: Long = 0L,
    val retryCount: Int = 0,
) {
    /** Strongly typed [DownloadState] decoded without throwing. */
    val downloadState: DownloadState get() = DownloadState.fromStored(status)

    /** Strongly typed [AudioFormat] decoded without throwing. */
    val audioFormat: AudioFormat get() = AudioFormat.fromStored(format)

    /** Converts this entity back into a domain [MusicTrack]. */
    fun toMusicTrack(): MusicTrack =
        MusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            album = album,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            discNumber = discNumber,
            discTotal = discTotal,
            year = year,
            genre = genre,
            durationSeconds = durationSeconds,
            thumbnailUrl = thumbnailUrl,
            lyrics = lyrics,
        )

    /** Converts this entity's metadata fields into [AudioTags] with optional [coverArt]. */
    fun toAudioTags(
        coverArt: ByteArray? = null,
        includeLyrics: Boolean = true,
    ): AudioTags =
        AudioTags(
            title = title,
            artist = artist,
            albumArtist = albumArtist.ifBlank { artist },
            album = album,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            discNumber = discNumber,
            discTotal = discTotal,
            year = year,
            genre = genre,
            lyrics = if (includeLyrics) lyrics else "",
            comment = "yt:$videoId",
            coverArt = coverArt,
            coverMimeType = "image/jpeg",
        )
}

/** Room 3 database storing the persistent bulk download queue and completed library history. */
@Database(
    entities = [QueueTrackEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class DownloadQueueDb : RoomDatabase() {
    abstract fun queueTrackDao(): QueueTrackDao

    /** Schema migrations for [DownloadQueueDb]. */
    companion object : DatabaseMigrations {
        override val migrations = emptyList<androidx.room3.migration.Migration>()
    }
}
