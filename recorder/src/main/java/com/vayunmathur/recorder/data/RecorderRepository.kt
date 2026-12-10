package com.vayunmathur.recorder.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * Single owner of [RecorderDatabase] and of the audio files it indexes.
 * Files live in `<filesDir>/recordings/`; deleting a recording deletes
 * its file first, then its row, so a row never points at a missing file
 * after a successful delete.
 */
class RecorderRepository private constructor(
    context: Context,
) : RoomRepository<RecorderDatabase>(context, RecorderDatabase::class, DB_NAME) {
    private val dao get() = db.recordingDao()

    /** All recordings, newest first. */
    val recordings: Flow<List<Recording>> get() = dao.getAllFlow()

    fun recordingFlow(id: Long): Flow<Recording?> = dao.getByIdFlow(id)

    suspend fun getAll(): List<Recording> = dao.getAll()

    suspend fun getById(id: Long): Recording? = dao.getById(id)

    /** Inserts (id 0) or updates a recording row; returns its row id. */
    suspend fun upsert(value: Recording): Long = dao.upsert(value)

    /** Stores the (possibly user-corrected) transcript; unknown id is a no-op returning false. */
    suspend fun updateTranscript(
        id: Long,
        transcript: String,
    ): Boolean {
        val current = dao.getById(id) ?: return false
        dao.upsert(current.copy(transcript = transcript))
        return true
    }

    /** Renames a recording; a blank or unknown id is a no-op returning false. */
    suspend fun rename(
        id: Long,
        title: String,
    ): Boolean {
        val current = dao.getById(id) ?: return false
        if (title.isBlank()) return false
        dao.upsert(current.copy(title = title))
        return true
    }

    /** Deletes the audio file and then the row. Returns false for an unknown id. */
    suspend fun delete(id: Long): Boolean {
        val current = dao.getById(id) ?: return false
        fileFor(current).delete()
        dao.deleteById(id)
        return true
    }

    /** Directory holding every recording's audio file; created on demand. */
    fun recordingsDir(): File = File(appContext.filesDir, RECORDINGS_DIR).apply { mkdirs() }

    /** The audio file for [recording] (which may not exist yet while recording). */
    fun fileFor(recording: Recording): File = File(recordingsDir(), recording.fileName)

    /** A fresh, not-yet-existing file to record into. */
    fun newRecordingFile(fileName: String): File = File(recordingsDir(), fileName)

    /** Process-wide RecorderRepository singleton. */
    companion object {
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
