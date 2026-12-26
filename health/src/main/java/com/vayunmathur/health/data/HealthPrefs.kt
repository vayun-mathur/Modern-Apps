package com.vayunmathur.health.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils

/**
 * Single preferences owner for `:health`.
 *
 * Owns the `"sync"` [SharedPreferences] (Health Connect PHR data source cache),
 * the `"ui"` [SharedPreferences] (Today screen filter preference), and the
 * [DataStoreUtils] Health Connect fitness changes token. Every read guards
 * against type corruption ([ClassCastException]) by clearing the malformed key
 * and returning its documented default.
 */
object HealthPrefs {
    private const val TAG = "HealthPrefs"
    private const val SYNC_PREFS_NAME = "sync"
    private const val UI_PREFS_NAME = "ui"
    private const val KEY_PHR_DATA_SOURCE_ID = "phr_data_source_id"
    private const val KEY_PHR_OWNED_DATA_SOURCE_IDS = "phr_owned_data_source_ids"
    private const val KEY_TODAY_SHOW_ALL_METRICS = "today_show_all_metrics"
    private const val KEY_HC_CHANGES_TOKEN = "hc_token"

    /** Opens the `"sync"` [SharedPreferences] backing Health Connect sync metadata. */
    fun syncPreferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)

    /** Opens the `"ui"` [SharedPreferences] backing user-facing display preferences. */
    fun uiPreferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)

    /** Whether Today shows empty/zero metrics (`true` = All) or only populated ones (`false` = Available). */
    fun todayShowAllMetrics(context: Context): Boolean {
        val prefs = uiPreferences(context)
        return try {
            prefs.getBoolean(KEY_TODAY_SHOW_ALL_METRICS, false)
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupted $KEY_TODAY_SHOW_ALL_METRICS preference; resetting to default", e)
            prefs.edit { remove(KEY_TODAY_SHOW_ALL_METRICS) }
            false
        }
    }

    /** Persists whether Today shows all metrics (`true`) or only available ones (`false`). */
    fun setTodayShowAllMetrics(
        context: Context,
        showAll: Boolean,
    ) {
        uiPreferences(context).edit {
            putBoolean(KEY_TODAY_SHOW_ALL_METRICS, showAll)
        }
    }

    /** Cached PHR data source id, or `null` if unset or corrupted. */
    fun phrDataSourceId(context: Context): String? {
        val prefs = syncPreferences(context)
        return try {
            prefs.getString(KEY_PHR_DATA_SOURCE_ID, null)
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupted $KEY_PHR_DATA_SOURCE_ID preference; resetting to default", e)
            prefs.edit { remove(KEY_PHR_DATA_SOURCE_ID) }
            null
        }
    }

    /** Every PHR data source id this app has owned, or empty if unset or corrupted. */
    fun phrOwnedDataSourceIds(context: Context): Set<String> {
        val prefs = syncPreferences(context)
        return try {
            // Copy to an immutable set: SharedPreferences returns a live internal reference.
            prefs.getStringSet(KEY_PHR_OWNED_DATA_SOURCE_IDS, null)?.toSet().orEmpty()
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupted $KEY_PHR_OWNED_DATA_SOURCE_IDS preference; resetting to default", e)
            prefs.edit { remove(KEY_PHR_OWNED_DATA_SOURCE_IDS) }
            emptySet()
        }
    }

    /** Records [id] as the current PHR data source and adds it to the owned history set. */
    fun cachePhrDataSourceId(
        context: Context,
        id: String,
    ) {
        val prefs = syncPreferences(context)
        val owned = phrOwnedDataSourceIds(context)
        prefs.edit {
            putString(KEY_PHR_DATA_SOURCE_ID, id)
            putStringSet(KEY_PHR_OWNED_DATA_SOURCE_IDS, owned + id)
        }
    }

    /** Whether [dataSourceId] is, or previously was, owned by this app. */
    fun isOwnPhrDataSource(
        context: Context,
        dataSourceId: String,
    ): Boolean = dataSourceId == phrDataSourceId(context) || dataSourceId in phrOwnedDataSourceIds(context)

    /** Reads the saved Health Connect fitness changes token, or `null` if absent. */
    suspend fun getHealthConnectToken(context: Context): String? =
        DataStoreUtils.getInstance(context.applicationContext).getString(KEY_HC_CHANGES_TOKEN)

    /** Saves the Health Connect fitness changes token. */
    suspend fun setHealthConnectToken(
        context: Context,
        token: String,
    ) {
        DataStoreUtils.getInstance(context.applicationContext).setString(KEY_HC_CHANGES_TOKEN, token)
    }
}
