package com.vayunmathur.uniflix.data

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import com.vayunmathur.uniflix.domain.AddonKind
import kotlinx.coroutines.flow.Flow

/**
 * One installed URL addon: its manifest identity, placement, and last-known
 * health. [addonId] is unique: one plugin id installs exactly one row.
 */
@Entity(indices = [Index(value = ["addonId"], unique = true)])
data class AddonEntity(
    @PrimaryKey(autoGenerate = true) val dbId: Long = 0L,
    val manifestUrl: String,
    val baseUrl: String,
    val addonId: String,
    val name: String,
    val version: String = "",
    val enabled: Boolean = true,
    /** Lower resolves first; ties broken by install order. */
    val priority: Int = 0,
    /** Per-addon settings JSON (opaque key-values, edited in the addon detail screen). */
    val configJson: String = "{}",
    /** Last fetch/resolve failure, shown as a badge; null when healthy. */
    val lastError: String? = null,
    val updatedAt: Long = 0L,
    /** `http` for URL addons, `js` for installable JavaScript plugins. */
    val kind: String = "http",
    /** Full plugin file source; only set when [kind] is `js`. */
    val jsSource: String = "",
)

/** Contract for addon dao. */
@Dao
interface AddonDao {
    @Query("SELECT * FROM AddonEntity ORDER BY priority ASC, dbId ASC")
    fun observeAllOrdered(): Flow<List<AddonEntity>>

    @Query("SELECT * FROM AddonEntity WHERE enabled = 1 ORDER BY priority ASC, dbId ASC")
    fun observeEnabledOrdered(): Flow<List<AddonEntity>>

    @Query("SELECT * FROM AddonEntity WHERE dbId = :dbId")
    suspend fun getById(dbId: Long): AddonEntity?

    @Query("SELECT * FROM AddonEntity WHERE manifestUrl = :manifestUrl")
    suspend fun getByManifestUrl(manifestUrl: String): AddonEntity?

    @Query("SELECT * FROM AddonEntity WHERE addonId = :addonId")
    suspend fun getByAddonId(addonId: String): AddonEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(value: AddonEntity): Long

    /**
     * Atomic install/update keyed by plugin identity: looks the addon up by
     * [AddonEntity.addonId] (falling back to manifest URL for URL addons
     * whose id changed) and either targeted-updates that row or inserts a
     * new one at max(priority)+1, all in one transaction. Concurrent imports
     * of one plugin can therefore never create duplicate rows; an insert
     * that loses the race to the unique index falls back to updating the
     * winner's row.
     */
    @Transaction
    suspend fun installOrUpdate(value: AddonEntity): AddonInstallResult {
        val existing = getByAddonId(value.addonId) ?: getByManifestUrl(value.manifestUrl)
        if (existing != null) {
            updateInstalled(existing.dbId, value)
            return AddonInstallResult(existing.dbId, created = false)
        }
        val inserted = insertIgnore(value.copy(priority = (maxPriority() ?: -1) + 1))
        if (inserted != -1L) return AddonInstallResult(inserted, created = true)
        val raced = getByAddonId(value.addonId) ?: getByManifestUrl(value.manifestUrl)
            ?: error("Addon insert ignored but no existing row for ${value.addonId}")
        updateInstalled(raced.dbId, value)
        return AddonInstallResult(raced.dbId, created = false)
    }

    private suspend fun updateInstalled(dbId: Long, value: AddonEntity) {
        if (value.kind == AddonKind.JS) {
            updateJsPlugin(dbId, value.manifestUrl, value.addonId, value.name, value.version, value.jsSource, value.updatedAt)
        } else {
            updateManifestIdentity(
                dbId, value.manifestUrl, value.baseUrl, value.addonId,
                value.name, value.version, value.updatedAt,
            )
        }
    }

    @Query("SELECT COUNT(*) FROM AddonEntity")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(value: AddonEntity): Long

    @Query("DELETE FROM AddonEntity WHERE dbId = :dbId")
    suspend fun deleteById(dbId: Long)

    @Query("UPDATE AddonEntity SET enabled = :enabled WHERE dbId = :dbId")
    suspend fun setEnabled(dbId: Long, enabled: Boolean)

    @Query("UPDATE AddonEntity SET priority = :priority WHERE dbId = :dbId")
    suspend fun setPriority(dbId: Long, priority: Int)

    @Query("SELECT MAX(priority) FROM AddonEntity")
    suspend fun maxPriority(): Int?

    /**
     * Swaps two addons' priorities atomically so reorder never leaves a
     * duplicate. Both rows are re-read inside the transaction: callers pass
     * only ids, so a priority changed since the caller's snapshot cannot be
     * swapped back in stale. Tied rows are untied (first keeps the value,
     * second moves one below) so a later swap can actually reorder them.
     */
    @Transaction
    suspend fun swapPriorities(firstDbId: Long, secondDbId: Long) {
        val first = getById(firstDbId) ?: return
        val second = getById(secondDbId) ?: return
        if (first.priority == second.priority) {
            setPriority(second.dbId, second.priority + 1)
        } else {
            setPriority(first.dbId, second.priority)
            setPriority(second.dbId, first.priority)
        }
    }

    @Query("UPDATE AddonEntity SET lastError = :error WHERE dbId = :dbId")
    suspend fun setError(dbId: Long, error: String?)

    @Query("UPDATE AddonEntity SET configJson = :config WHERE dbId = :dbId")
    suspend fun setConfig(dbId: Long, config: String)

    /**
     * Refresh/re-add identity write: manifest fields only, by [dbId].
     *
     * Never writes `enabled`, `priority`, `configJson` or `jsSource`, so a
     * refresh that started before a concurrent toggle/reorder/config save
     * cannot revert it (a full-entity upsert of the stale snapshot could,
     * resurrecting even a signed-out session stored in the config). Returns
     * the row count: 0 when the addon was deleted mid-refresh, in which case
     * the caller must not re-insert it.
     */
    @Query(
        "UPDATE AddonEntity SET manifestUrl = :manifestUrl, baseUrl = :baseUrl, " +
            "addonId = :addonId, name = :name, version = :version, kind = 'http', jsSource = '', " +
            "lastError = NULL, updatedAt = :updatedAt WHERE dbId = :dbId",
    )
    suspend fun updateManifestIdentity(
        dbId: Long,
        manifestUrl: String,
        baseUrl: String,
        addonId: String,
        name: String,
        version: String,
        updatedAt: Long,
    ): Int

    /**
     * JS re-import write: identity plus plugin source only, by [dbId].
     * Same targeted-update contract as [updateManifestIdentity]: user state
     * (config, enabled, priority) survives, and a deleted row stays deleted.
     */
    @Query(
        "UPDATE AddonEntity SET addonId = :addonId, name = :name, version = :version, " +
            "kind = 'js', baseUrl = '', manifestUrl = :manifestUrl, jsSource = :jsSource, lastError = NULL, " +
            "updatedAt = :updatedAt WHERE dbId = :dbId",
    )
    suspend fun updateJsPlugin(
        dbId: Long,
        manifestUrl: String,
        addonId: String,
        name: String,
        version: String,
        jsSource: String,
        updatedAt: Long,
    ): Int
}

/** Outcome of [AddonDao.installOrUpdate]: the row id and whether it was new. */
data class AddonInstallResult(val dbId: Long, val created: Boolean)
