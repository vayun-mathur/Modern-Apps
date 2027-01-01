package com.vayunmathur.musichoarder.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/** Data access object for persistent download queue and completed hoard library records. */
@Dao
interface QueueTrackDao {
    @Query("SELECT * FROM queue_tracks ORDER BY addedAtMillis DESC")
    fun observeAll(): Flow<List<QueueTrackEntity>>

    @Query("SELECT * FROM queue_tracks WHERE status != 'DONE' ORDER BY addedAtMillis ASC")
    fun observeActiveQueue(): Flow<List<QueueTrackEntity>>

    @Query("SELECT * FROM queue_tracks WHERE status = 'DONE' ORDER BY completedAtMillis DESC")
    fun observeCompleted(): Flow<List<QueueTrackEntity>>

    @Query("SELECT * FROM queue_tracks WHERE videoId = :videoId LIMIT 1")
    suspend fun getById(videoId: String): QueueTrackEntity?

    @Query("SELECT videoId FROM queue_tracks WHERE status = 'DONE'")
    suspend fun getCompletedVideoIds(): List<String>

    @Query("SELECT videoId FROM queue_tracks WHERE status IN ('QUEUED', 'DOWNLOADING', 'TAGGING', 'PAUSED')")
    suspend fun getActiveVideoIds(): List<String>

    @Query("SELECT * FROM queue_tracks WHERE status = 'QUEUED' ORDER BY addedAtMillis ASC")
    suspend fun getQueuedTracks(): List<QueueTrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<QueueTrackEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: QueueTrackEntity)

    @Query(
        "UPDATE queue_tracks SET status = :status, progressPercent = :progress, " +
            "bytesDownloaded = :bytesDownloaded, totalBytes = :totalBytes, errorMessage = :errorMessage " +
            "WHERE videoId = :videoId",
    )
    suspend fun updateProgress(
        videoId: String,
        status: String,
        progress: Int,
        bytesDownloaded: Long,
        totalBytes: Long,
        errorMessage: String = "",
    )

    @Query("UPDATE queue_tracks SET status = :status, errorMessage = :errorMessage WHERE videoId = :videoId")
    suspend fun updateStatus(
        videoId: String,
        status: String,
        errorMessage: String = "",
    )

    @Query(
        "UPDATE queue_tracks SET status = 'DONE', progressPercent = 100, bytesDownloaded = :finalBytes, " +
            "totalBytes = :finalBytes, mediaStoreUri = :uri, relativePath = :relativePath, " +
            "fileName = :fileName, format = :format, errorMessage = '', completedAtMillis = :completedAtMillis " +
            "WHERE videoId = :videoId",
    )
    suspend fun markCompleted(
        videoId: String,
        finalBytes: Long,
        uri: String,
        relativePath: String,
        fileName: String,
        format: String,
        completedAtMillis: Long,
    )

    @Query("UPDATE queue_tracks SET status = 'PAUSED' WHERE status IN ('QUEUED', 'DOWNLOADING', 'TAGGING')")
    suspend fun pauseAllActive()

    @Query("UPDATE queue_tracks SET status = 'QUEUED', errorMessage = '' WHERE status = 'PAUSED'")
    suspend fun resumeAllPaused()

    @Query("UPDATE queue_tracks SET status = 'QUEUED', errorMessage = '', progressPercent = 0 WHERE status = 'FAILED'")
    suspend fun retryAllFailed()

    @Query("UPDATE queue_tracks SET status = 'QUEUED', errorMessage = '' WHERE status IN ('DOWNLOADING', 'TAGGING')")
    suspend fun resetInProgressToQueued()

    @Query("DELETE FROM queue_tracks WHERE videoId = :videoId")
    suspend fun deleteById(videoId: String)

    @Query("DELETE FROM queue_tracks WHERE status = 'DONE'")
    suspend fun clearCompleted()
}
