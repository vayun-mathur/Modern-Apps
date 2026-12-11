package com.vayunmathur.translate.data

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Delete
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import com.vayunmathur.library.util.DatabaseHelper
import kotlinx.coroutines.flow.Flow

const val TRANSLATE_DB_NAME = "translate-db"

/**
 * Backup config for the platform BackupAgent: the encrypted DB name paired
 * with the live SQLCipher passphrase. The codec exports the DB to plaintext
 * inside the backup payload and re-encrypts it under the new device's key,
 * so the raw encrypted file and its keystore-wrapped passphrase never have
 * to travel (see res/xml/data_extraction_rules.xml).
 *
 * On a restore target the passphrase does not exist yet — the key is
 * mint-on-first-use in the database builder — so reading the config mints it
 * the same way the builder does; the import side then encrypts under a
 * passphrase this device can open afterwards.
 */
fun translateDbConfigs(context: Context): List<Pair<String, String>> =
    listOf(TRANSLATE_DB_NAME to translateDbPassphrase(context))

/** The SQLCipher passphrase for [TRANSLATE_DB_NAME], minting it on first use. */
internal fun translateDbPassphrase(context: Context): String {
    val helper = DatabaseHelper(context.applicationContext)
    if (!helper.isKeyGenerated()) {
        helper.generateKey()
        return helper.createAndStorePassphrase(helper.getCipherForEncryption())
    }
    return helper.getPassphrase()
}

/**
 * One saved translation: the source text, its translation, and the language pair.
 *
 * A row is created the first time a translation completes and refreshed (same id,
 * bumped [createdAt]) when the same input + pair translates again, so re-translating
 * moves the entry to the top instead of duplicating it. [isFavorite] pins the entry:
 * favorites survive [TranslateRepository.pruneHistory] and sort first in history.
 */
@Entity
data class TranslationRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceText: String,
    val translatedText: String,
    val sourceLang: String,
    val targetLang: String,
    val isFavorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Room DAO for saved translation history and favourites. */
@Dao
interface TranslationDao {
    @Query("SELECT * FROM TranslationRecord ORDER BY isFavorite DESC, createdAt DESC")
    fun getHistoryFlow(): Flow<List<TranslationRecord>>

    @Query("SELECT * FROM TranslationRecord WHERE isFavorite = 1 ORDER BY createdAt DESC")
    fun getFavoritesFlow(): Flow<List<TranslationRecord>>

    /** The existing row for this exact input + pair, if any (for dedupe on re-translate). */
    @Query(
        "SELECT * FROM TranslationRecord WHERE sourceText = :source AND sourceLang = :src " +
            "AND targetLang = :tgt LIMIT 1",
    )
    suspend fun findDuplicate(
        source: String,
        src: String,
        tgt: String,
    ): TranslationRecord?

    @Upsert
    suspend fun upsert(value: TranslationRecord): Long

    @Query("UPDATE TranslationRecord SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(
        id: Long,
        favorite: Boolean,
    )

    @Delete
    suspend fun delete(value: TranslationRecord): Int

    @Query("DELETE FROM TranslationRecord WHERE isFavorite = 0")
    suspend fun clearHistory()

    /** Non-favorites past [keepNewest], oldest first — the prune candidates. */
    @Query(
        "SELECT id FROM TranslationRecord WHERE isFavorite = 0 " +
            "ORDER BY createdAt DESC LIMIT -1 OFFSET :keepNewest",
    )
    suspend fun overflowIds(keepNewest: Int): List<Long>

    @Query("DELETE FROM TranslationRecord WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}

/** Room database holding saved translations. */
@Database(entities = [TranslationRecord::class], version = 1, exportSchema = true)
abstract class TranslateDatabase : RoomDatabase() {
    abstract fun translationDao(): TranslationDao
}
