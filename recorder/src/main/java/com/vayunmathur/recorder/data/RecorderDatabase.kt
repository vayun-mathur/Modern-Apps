package com.vayunmathur.recorder.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Delete
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import com.vayunmathur.library.util.DatabaseMigrations
import kotlinx.coroutines.flow.Flow

/** Database file name (SQLCipher-encrypted; see RecorderRepository). */
const val DB_NAME = "recorder-db"

/** Room access for recordings, newest first. */
@Dao
interface RecordingDao {
    @Query("SELECT * FROM Recording ORDER BY createdAt DESC, id DESC")
    fun getAllFlow(): Flow<List<Recording>>

    @Query("SELECT * FROM Recording ORDER BY createdAt DESC, id DESC")
    suspend fun getAll(): List<Recording>

    @Query("SELECT * FROM Recording WHERE id = :id")
    fun getByIdFlow(id: Long): Flow<Recording?>

    @Query("SELECT * FROM Recording WHERE id = :id")
    suspend fun getById(id: Long): Recording?

    @Upsert
    suspend fun upsert(value: Recording): Long

    @Delete
    suspend fun delete(value: Recording): Int

    @Query("DELETE FROM Recording WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM Recording WHERE fileName = :fileName")
    suspend fun countByFileName(fileName: String): Int
}

@Database(entities = [Recording::class], version = 1, exportSchema = true)
/** Room database holding the recording index. */
abstract class RecorderDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao

    /** Migrations for RecorderDatabase (none yet at version 1). */
    companion object : DatabaseMigrations {
        override val migrations: List<Migration> = emptyList()
    }
}
