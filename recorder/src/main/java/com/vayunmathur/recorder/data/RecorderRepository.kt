package com.vayunmathur.recorder.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.recorder.domain.isSafeRecordingFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Storage seam consumed by [com.vayunmathur.recorder.platform.RecorderViewModel] for deterministic JVM tests. */
internal interface RecordingStore {
    val recordings: Flow<List<Recording>>

    fun recordingFlow(id: Long): Flow<Recording?>

    suspend fun getById(id: Long): Recording?

    suspend fun upsert(value: Recording): Long

    suspend fun updateTranscript(
        id: Long,
        transcript: String,
    ): Boolean

    suspend fun rename(
        id: Long,
        title: String,
    ): Boolean

    suspend fun delete(id: Long): Boolean

    suspend fun deleteOrphanFile(fileName: String): Boolean

    fun fileFor(recording: Recording): File?

    fun newRecordingFile(fileName: String): File?
}

/**
 * Single owner of [RecorderDatabase] and of the audio files it indexes.
 * Files live in `<filesDir>/recordings/`; deleting a recording deletes
 * its file first, then its row, so a row never points at a missing file
 * after a successful delete.
 */
class RecorderRepository private constructor(
    context: Context,
) : RoomRepository<RecorderDatabase>(context, RecorderDatabase::class, DB_NAME),
    RecordingStore {
    private val dao get() = db.recordingDao()

    /** All recordings, newest first. */
    override val recordings: Flow<List<Recording>> get() = dao.getAllFlow()

    override fun recordingFlow(id: Long): Flow<Recording?> = dao.getByIdFlow(id)

    suspend fun getAll(): List<Recording> = dao.getAll()

    override suspend fun getById(id: Long): Recording? = dao.getById(id)

    /** Inserts (id 0) or updates a recording row; returns its row id. */
    override suspend fun upsert(value: Recording): Long = dao.upsert(value)

    /** Stores the (possibly user-corrected) transcript; unknown id is a no-op returning false. */
    override suspend fun updateTranscript(
        id: Long,
        transcript: String,
    ): Boolean {
        val current = dao.getById(id) ?: return false
        dao.upsert(current.copy(transcript = transcript))
        return true
    }

    /** Renames a recording; a blank or unknown id is a no-op returning false. */
    override suspend fun rename(
        id: Long,
        title: String,
    ): Boolean {
        val current = dao.getById(id) ?: return false
        if (title.isBlank()) return false
        dao.upsert(current.copy(title = title))
        return true
    }

    /** Deletes the audio file off the main thread and then the row. Returns false for an unknown id. */
    override suspend fun delete(id: Long): Boolean {
        val current = dao.getById(id) ?: return false
        withContext(Dispatchers.IO) {
            val file = fileFor(current)
            if (file != null && file.exists() && !file.delete()) {
                Log.status(TAG, "Failed to delete audio file for recording id=$id")
            }
        }
        dao.deleteById(id)
        return true
    }

    /**
     * Deletes an orphaned partial file left behind by an interrupted recording
     * take, only if no saved Room row references [fileName].
     */
    override suspend fun deleteOrphanFile(fileName: String): Boolean {
        if (!isSafeRecordingFileName(fileName)) return false
        if (dao.countByFileName(fileName) > 0) return false
        return withContext(Dispatchers.IO) {
            val file = resolveRecordingFile(fileName, createDir = false) ?: return@withContext false
            if (!file.exists()) return@withContext false
            val deleted = file.delete()
            if (!deleted) {
                Log.status(TAG, "Failed to delete orphaned recording file")
            }
            deleted
        }
    }

    /** Directory holding every recording's audio file; created only when [create] is true. */
    fun recordingsDir(create: Boolean = false): File =
        File(appContext.filesDir, RECORDINGS_DIR).apply {
            if (create) mkdirs()
        }

    /**
     * The validated audio file for [recording], or null if [Recording.fileName]
     * fails path-safety validation.
     */
    override fun fileFor(recording: Recording): File? = resolveRecordingFile(recording.fileName, createDir = false)

    /**
     * A fresh, validated file inside `recordings/` to record into (creates the
     * directory on demand; callers should invoke off the main thread).
     */
    override fun newRecordingFile(fileName: String): File? = resolveRecordingFile(fileName, createDir = true)

    private fun resolveRecordingFile(
        fileName: String,
        createDir: Boolean,
    ): File? {
        if (!isSafeRecordingFileName(fileName)) {
            Log.error(TAG, "Rejected unsafe recording file name")
            return null
        }
        val dir = recordingsDir(create = createDir)
        val candidate = File(dir, fileName)
        return try {
            val canonicalDir = dir.canonicalFile
            val canonicalCandidate = candidate.canonicalFile
            if (canonicalCandidate.parentFile != canonicalDir) {
                Log.error(TAG, "Rejected recording path outside recordings directory")
                null
            } else {
                canonicalCandidate
            }
        } catch (expected: IOException) {
            Log.error(TAG, "Failed to canonicalize recording file path", expected)
            null
        }
    }

    /** Process-wide RecorderRepository singleton. */
    companion object {
        private const val TAG = "RecorderRepository"

        /** App-private sub-directory (under files/) holding recording audio. */
        const val RECORDINGS_DIR = "recordings"

        @Volatile
        private var instance: RecorderRepository? = null

        fun get(context: Context): RecorderRepository =
            instance ?: synchronized(this) {
                instance ?: RecorderRepository(context).also { instance = it }
            }
    }
}
