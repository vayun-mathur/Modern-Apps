
package com.vayunmathur.wallet.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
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

    @Query("DELETE FROM Pass WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [Pass::class], version = 1, exportSchema = true)
/** Wallet Database: a room database implementation for wallet database. */
abstract class WalletDatabase : RoomDatabase() {
    abstract fun passDao(): PassDao
}
