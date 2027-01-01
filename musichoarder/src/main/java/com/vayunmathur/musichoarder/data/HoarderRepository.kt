package com.vayunmathur.musichoarder.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.domain.HoarderSettings
import com.vayunmathur.musichoarder.domain.LibraryPathPlanner
import com.vayunmathur.musichoarder.domain.MusicTrack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Result of enqueueing one or more tracks into [HoarderRepository]. */
data class EnqueueSummary(
    val addedCount: Int,
    val skippedDuplicateCount: Int,
)

/** Tag edits submitted from the inline Tag Editor dialog. */
data class TrackTagEdits(
    val videoId: String,
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val trackNumber: Int,
    val trackTotal: Int,
    val year: String,
    val genre: String,
    val lyrics: String,
)

/**
 * Single repository owning [DownloadQueueDb] (Room 3 via [RoomRepository]) and [MusicHoarderPrefs].
 */
class HoarderRepository private constructor(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RoomRepository<DownloadQueueDb>(context, DownloadQueueDb::class, DB_NAME) {
    /** Single DataStore preferences owner for MusicHoarder. */
    val prefs: MusicHoarderPrefs = MusicHoarderPrefs(appContext)

    val allTracks: Flow<List<QueueTrackEntity>> get() = db.queueTrackDao().observeAll()
    val queueTracks: Flow<List<QueueTrackEntity>> get() = db.queueTrackDao().observeActiveQueue()
    val completedTracks: Flow<List<QueueTrackEntity>> get() = db.queueTrackDao().observeCompleted()
    val settings: Flow<HoarderSettings> get() = prefs.settings

    /** Looks up a single track row by [videoId]. */
    suspend fun getTrack(videoId: String): QueueTrackEntity? =
        withContext(ioDispatcher) { db.queueTrackDao().getById(videoId) }

    /** Returns all currently queued rows in FIFO order. */
    suspend fun getQueuedTracks(): List<QueueTrackEntity> =
        withContext(ioDispatcher) { db.queueTrackDao().getQueuedTracks() }

    /** Recovers any rows left mid-download after process death back to `QUEUED`. */
    suspend fun recoverInterruptedDownloads() {
        withContext(ioDispatcher) { db.queueTrackDao().resetInProgressToQueued() }
    }

    /**
     * Enqueues [tracks] for download, respecting [skipDuplicates] against already-completed and
     * active queue entries. Returns counts of newly added vs skipped items.
     */
    suspend fun enqueueTracks(
        tracks: List<MusicTrack>,
        format: AudioFormat,
        skipDuplicates: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): EnqueueSummary =
        withContext(ioDispatcher) {
            val dao = db.queueTrackDao()
            val existing = HashSet<String>()
            existing.addAll(dao.getActiveVideoIds())
            if (skipDuplicates) {
                existing.addAll(dao.getCompletedVideoIds())
            }
            val filtered = LibraryPathPlanner.filterNewTracks(tracks, existing, skipDuplicates = true)
            val entities =
                filtered.mapIndexed { idx, track ->
                    QueueTrackEntity(
                        videoId = track.videoId,
                        title = track.title.ifBlank { track.videoId },
                        artist = track.artist,
                        albumArtist = track.albumArtist.ifBlank { track.artist },
                        album = track.album,
                        trackNumber = track.trackNumber,
                        trackTotal = track.trackTotal,
                        discNumber = track.discNumber,
                        discTotal = track.discTotal,
                        year = track.year,
                        genre = track.genre,
                        durationSeconds = track.durationSeconds,
                        thumbnailUrl = track.thumbnailUrl,
                        lyrics = track.lyrics,
                        format = format.name,
                        status = DownloadState.QUEUED.name,
                        addedAtMillis = nowMillis + idx,
                    )
                }
            if (entities.isNotEmpty()) {
                dao.upsertAll(entities)
            }
            EnqueueSummary(
                addedCount = entities.size,
                skippedDuplicateCount = (tracks.size - entities.size).coerceAtLeast(0),
            )
        }

    /** Updates byte progress and state for a track in Room. */
    suspend fun updateProgress(
        videoId: String,
        state: DownloadState,
        progressPercent: Int,
        bytesDownloaded: Long,
        totalBytes: Long,
    ) {
        withContext(ioDispatcher) {
            db.queueTrackDao().updateProgress(
                videoId = videoId,
                status = state.name,
                progress = progressPercent.coerceIn(0, MAX_PROGRESS_PERCENT),
                bytesDownloaded = bytesDownloaded,
                totalBytes = totalBytes,
            )
        }
    }

    /** Updates just the status and optional error message for one track. */
    suspend fun updateStatus(
        videoId: String,
        state: DownloadState,
        errorMessage: String = "",
    ) {
        withContext(ioDispatcher) {
            db.queueTrackDao().updateStatus(videoId, state.name, errorMessage)
        }
    }

    /** Marks a track as completed with its persisted MediaStore URI and relative path. */
    suspend fun markCompleted(
        videoId: String,
        finalBytes: Long,
        mediaStoreUri: String,
        relativePath: String,
        fileName: String,
        format: AudioFormat,
        completedAtMillis: Long = System.currentTimeMillis(),
    ) {
        withContext(ioDispatcher) {
            db.queueTrackDao().markCompleted(
                videoId = videoId,
                finalBytes = finalBytes,
                uri = mediaStoreUri,
                relativePath = relativePath,
                fileName = fileName,
                format = format.name,
                completedAtMillis = completedAtMillis,
            )
        }
    }

    /** Persists enriched metadata (e.g. fallback title/artist/lyrics from player/next) into Room. */
    suspend fun updateTrackMetadata(entity: QueueTrackEntity) {
        withContext(ioDispatcher) { db.queueTrackDao().upsert(entity) }
    }

    /** Applies user edits from the inline Tag Editor and returns the updated entity. */
    suspend fun applyTagEdits(edits: TrackTagEdits): QueueTrackEntity? =
        withContext(ioDispatcher) {
            val current = db.queueTrackDao().getById(edits.videoId) ?: return@withContext null
            val updated =
                current.copy(
                    title = edits.title.trim().ifBlank { current.title },
                    artist = edits.artist.trim(),
                    albumArtist = edits.albumArtist.trim().ifBlank { edits.artist.trim() },
                    album = edits.album.trim(),
                    trackNumber = edits.trackNumber.coerceAtLeast(0),
                    trackTotal = edits.trackTotal.coerceAtLeast(0),
                    year = edits.year.trim(),
                    genre = edits.genre.trim(),
                    lyrics = edits.lyrics.trim(),
                )
            db.queueTrackDao().upsert(updated)
            updated
        }

    /** Pauses all queued/active tracks. */
    suspend fun pauseAll() {
        withContext(ioDispatcher) { db.queueTrackDao().pauseAllActive() }
    }

    /** Resumes all paused tracks back to `QUEUED`. */
    suspend fun resumeAll() {
        withContext(ioDispatcher) { db.queueTrackDao().resumeAllPaused() }
    }

    /** Re-queues all failed tracks for retry. */
    suspend fun retryFailed() {
        withContext(ioDispatcher) { db.queueTrackDao().retryAllFailed() }
    }

    /** Deletes one track row from the queue or history. */
    suspend fun removeTrack(videoId: String) {
        withContext(ioDispatcher) { db.queueTrackDao().deleteById(videoId) }
    }

    /** Clears all completed tracks from the Library history table (leaves saved audio files intact). */
    suspend fun clearCompleted() {
        withContext(ioDispatcher) { db.queueTrackDao().clearCompleted() }
    }

    /** Singleton accessor and test factory for [HoarderRepository]. */
    companion object {
        private const val MAX_PROGRESS_PERCENT = 100

        @Volatile
        private var instance: HoarderRepository? = null

        fun get(context: Context): HoarderRepository =
            instance ?: synchronized(this) {
                instance ?: HoarderRepository(context.applicationContext).also { instance = it }
            }

        /** Creates a fresh non-singleton instance for isolated JVM/Robolectric tests. */
        internal fun createForTest(
            context: Context,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): HoarderRepository = HoarderRepository(context, ioDispatcher)
    }
}
