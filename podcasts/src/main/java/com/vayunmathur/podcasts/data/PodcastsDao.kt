package com.vayunmathur.podcasts.data

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/** Room DAO for podcast shows and episodes. */
@Dao
interface PodcastsShowDao {
    @Query("SELECT * FROM PodcastShow ORDER BY subscribed DESC, title COLLATE NOCASE ASC")
    fun observeAllShows(): Flow<List<PodcastShow>>

    @Query("SELECT * FROM PodcastShow WHERE subscribed = 1 ORDER BY title COLLATE NOCASE ASC")
    fun observeSubscribedShows(): Flow<List<PodcastShow>>

    @Query("SELECT * FROM PodcastShow WHERE id = :showId")
    suspend fun showById(showId: String): PodcastShow?

    @Query("SELECT * FROM PodcastShow WHERE subscribed = 1")
    suspend fun subscribedShows(): List<PodcastShow>

    @Query("SELECT * FROM PodcastShow")
    suspend fun allShows(): List<PodcastShow>

    @Upsert
    suspend fun upsertShow(show: PodcastShow)

    @Upsert
    suspend fun upsertShows(shows: List<PodcastShow>)

    @Query("UPDATE PodcastShow SET subscribed = :subscribed, subscribedAtMillis = :timestamp WHERE id = :showId")
    suspend fun setSubscribed(
        showId: String,
        subscribed: Boolean,
        timestamp: Long,
    )

    @Query("UPDATE PodcastShow SET playbackSpeed = :speed WHERE id = :showId")
    suspend fun setShowSpeed(
        showId: String,
        speed: Float,
    )

    @Query("DELETE FROM PodcastShow WHERE id = :showId")
    suspend fun deleteShow(showId: String)

    @Query(
        "SELECT e.* FROM PodcastEpisode e INNER JOIN PodcastShow s ON e.showId = s.id " +
            "WHERE s.subscribed = 1 ORDER BY e.publishedAtMillis DESC",
    )
    fun observeSubscribedEpisodes(): Flow<List<PodcastEpisode>>

    @Query("SELECT * FROM PodcastEpisode WHERE showId = :showId ORDER BY publishedAtMillis DESC")
    fun observeEpisodesForShow(showId: String): Flow<List<PodcastEpisode>>

    @Query("SELECT * FROM PodcastEpisode WHERE downloadStatus != 0 ORDER BY publishedAtMillis DESC")
    fun observeDownloads(): Flow<List<PodcastEpisode>>

    @Query("SELECT * FROM PodcastEpisode WHERE id = :episodeId")
    suspend fun episodeById(episodeId: String): PodcastEpisode?

    @Query("SELECT * FROM PodcastEpisode WHERE showId = :showId")
    suspend fun episodesForShow(showId: String): List<PodcastEpisode>

    @Upsert
    suspend fun upsertEpisodes(episodes: List<PodcastEpisode>)

    @Query("UPDATE PodcastEpisode SET positionMs = :positionMs, played = :played WHERE id = :episodeId")
    suspend fun updateEpisodeProgress(
        episodeId: String,
        positionMs: Long,
        played: Boolean,
    )

    @Query(
        "UPDATE PodcastEpisode SET downloadStatus = :status, downloadProgress = :progress, " +
            "localFilePath = :localPath, fileSizeBytes = :fileSize WHERE id = :episodeId",
    )
    suspend fun updateEpisodeDownload(
        episodeId: String,
        status: Int,
        progress: Int,
        localPath: String?,
        fileSize: Long,
    )

    @Query("UPDATE PodcastEpisode SET chaptersJson = :chaptersJson WHERE id = :episodeId")
    suspend fun updateEpisodeChapters(
        episodeId: String,
        chaptersJson: String,
    )
}

/** Room DAO for the Up Next queue, local audiobooks, and timestamped bookmarks. */
@Dao
interface PodcastsLibraryDao {
    @Query("SELECT * FROM QueueItem ORDER BY sortOrder ASC")
    fun observeQueue(): Flow<List<QueueItem>>

    @Query("SELECT * FROM QueueItem ORDER BY sortOrder ASC")
    suspend fun queueItems(): List<QueueItem>

    @Upsert
    suspend fun upsertQueueItems(items: List<QueueItem>)

    @Query("DELETE FROM QueueItem WHERE itemId = :itemId")
    suspend fun removeFromQueue(itemId: String)

    @Query("DELETE FROM QueueItem")
    suspend fun clearQueue()

    @Transaction
    suspend fun replaceQueue(items: List<QueueItem>) {
        clearQueue()
        if (items.isNotEmpty()) upsertQueueItems(items)
    }

    @Query("SELECT * FROM Audiobook ORDER BY lastPlayedAtMillis DESC, addedAtMillis DESC")
    fun observeAudiobooks(): Flow<List<Audiobook>>

    @Query("SELECT * FROM Audiobook WHERE id = :bookId")
    suspend fun audiobookById(bookId: String): Audiobook?

    @Upsert
    suspend fun upsertAudiobook(book: Audiobook)

    @Query(
        "UPDATE Audiobook SET positionMs = :positionMs, completed = :completed, " +
            "lastPlayedAtMillis = :lastPlayedAtMillis WHERE id = :bookId",
    )
    suspend fun updateAudiobookProgress(
        bookId: String,
        positionMs: Long,
        completed: Boolean,
        lastPlayedAtMillis: Long,
    )

    @Query("UPDATE Audiobook SET playbackSpeed = :speed WHERE id = :bookId")
    suspend fun setAudiobookSpeed(
        bookId: String,
        speed: Float,
    )

    @Query("DELETE FROM Audiobook WHERE id = :bookId")
    suspend fun deleteAudiobook(bookId: String)

    @Query("SELECT * FROM Bookmark ORDER BY positionMs ASC")
    fun observeAllBookmarks(): Flow<List<Bookmark>>

    @Query("SELECT * FROM Bookmark WHERE mediaId = :mediaId ORDER BY positionMs ASC")
    fun observeBookmarksFor(mediaId: String): Flow<List<Bookmark>>

    @Upsert
    suspend fun upsertBookmark(bookmark: Bookmark)

    @Query("DELETE FROM Bookmark WHERE id = :bookmarkId")
    suspend fun deleteBookmark(bookmarkId: Long)

    @Query("DELETE FROM Bookmark WHERE mediaId = :mediaId")
    suspend fun deleteBookmarksFor(mediaId: String)
}
