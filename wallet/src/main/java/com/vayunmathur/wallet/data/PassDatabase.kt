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

/** Room DAO for stored passes and everyday cards. */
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

/** Room DAO for sensitive on-device identity documents (never synced to Wear). */
@Dao
interface IdentityDocumentDao {
    @Query("SELECT * FROM IdentityDocument ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<IdentityDocument>>

    @Query("SELECT * FROM IdentityDocument WHERE id = :id")
    fun observeById(id: String): Flow<IdentityDocument?>

    @Query("SELECT * FROM IdentityDocument WHERE id = :id")
    suspend fun byId(id: String): IdentityDocument?

    @Query("SELECT * FROM IdentityDocument")
    suspend fun all(): List<IdentityDocument>

    @Upsert
    suspend fun upsert(document: IdentityDocument)

    @Query("UPDATE IdentityDocument SET isPinned = :pinned, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setPinned(
        id: String,
        pinned: Boolean,
        updatedAt: Long,
    )

    @Query("DELETE FROM IdentityDocument WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [Pass::class, IdentityDocument::class], version = 3, exportSchema = true)
/** Room database for stored `.pkpass` passes, structured cards, boarding passes, and identity documents. */
abstract class WalletDatabase : RoomDatabase() {
    abstract fun passDao(): PassDao

    abstract fun identityDocumentDao(): IdentityDocumentDao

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

        /** v2 -> v3: adds structured card columns on Pass and creates IdentityDocument table. */
        val MIGRATION_2_3 =
            Migration(2, 3) { conn ->
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `cardCategory` TEXT NOT NULL DEFAULT ''")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `balanceCurrency` TEXT NOT NULL DEFAULT ''")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `cardPin` TEXT NOT NULL DEFAULT ''")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `membershipTier` TEXT NOT NULL DEFAULT ''")
                conn.execSQL("ALTER TABLE `Pass` ADD COLUMN `memberSinceDate` TEXT NOT NULL DEFAULT ''")
                conn.execSQL(
                    """CREATE TABLE IF NOT EXISTS `IdentityDocument` (
                        `id` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `subtitle` TEXT NOT NULL,
                        `fieldsJson` TEXT NOT NULL,
                        `frontPhotoFileName` TEXT NOT NULL,
                        `backPhotoFileName` TEXT NOT NULL,
                        `isPinned` INTEGER NOT NULL,
                        `notes` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )""",
                )
            }

        override val migrations: List<Migration> = listOf(MIGRATION_1_2, MIGRATION_2_3)
    }
}
