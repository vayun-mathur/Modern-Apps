package com.vayunmathur.wallet.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import com.vayunmathur.library.util.DatabaseMigrations
import kotlinx.coroutines.flow.Flow

const val DB_NAME = "wallet-db"

/** Room DAO for stored passes. */
@Dao
interface PassDao {
    @Query("SELECT * FROM Pass ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<Pass>>

    @Query("SELECT * FROM Pass WHERE id = :id")
    fun observeById(id: String): Flow<Pass?>

    @Query("SELECT * FROM Pass WHERE id = :id")
    suspend fun byId(id: String): Pass?

    @Query("SELECT * FROM Pass")
    suspend fun all(): List<Pass>

    @Upsert
    suspend fun upsert(pass: Pass)

    @Query("UPDATE Pass SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(
        id: String,
        pinned: Boolean,
    )

    @Query("UPDATE Pass SET notes = :notes WHERE id = :id")
    suspend fun updateNotes(
        id: String,
        notes: String,
    )

    @Query("UPDATE Pass SET flightStatusJson = :flightStatusJson WHERE id = :id")
    suspend fun updateFlightStatus(
        id: String,
        flightStatusJson: String,
    )

    @Query("DELETE FROM Pass WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [Pass::class], version = 2, exportSchema = true)
/** Room database for stored `.pkpass`, loyalty cards, and scanned boarding passes. */
abstract class WalletDatabase : RoomDatabase() {
    abstract fun passDao(): PassDao

    /** Schema migrations for [WalletDatabase]. */
    companion object : DatabaseMigrations {
        /** v1 -> v2: adds source, isPinned, notes, balance, and cached flightStatusJson columns. */
        val MIGRATION_1_2 =
            Migration(1, 2) { conn ->
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'PKPASS'")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `notes` TEXT NOT NULL DEFAULT ''")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `balance` TEXT NOT NULL DEFAULT ''")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `flightStatusJson` TEXT NOT NULL DEFAULT ''")
            }

        override val migrations: List<Migration> = listOf(MIGRATION_1_2)
    }
}
