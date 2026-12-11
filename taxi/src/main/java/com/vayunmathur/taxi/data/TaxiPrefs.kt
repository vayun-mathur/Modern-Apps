package com.vayunmathur.taxi.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val Context.taxiPrefsDataStore by preferencesDataStore(
    name = "taxi_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * App-level preferences owner for `:taxi`.
 *
 * Opens the app's non-secret preferences DataStore with automatic corruption
 * recovery (resetting to documented defaults on corrupt files) and runs all
 * reads/writes off the main thread.
 */
class TaxiPrefs(
    private val context: Context,
) {
    private val appContext = context.applicationContext
    private val askedNotificationsKey = booleanPreferencesKey("has_asked_notifications")

    /**
     * Returns whether the contextual post-booking notification prompt has
     * already been shown, defaulting to `false` on missing or corrupt prefs.
     */
    suspend fun hasAskedNotifications(): Boolean =
        withContext(Dispatchers.IO) {
            val stored =
                try {
                    appContext.taxiPrefsDataStore.data.first()[askedNotificationsKey]
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.status(TAG, "Failed to read taxi preferences; falling back to defaults", expected)
                    null
                }
            if (stored != null) return@withContext stored
            // Preserve the prior SharedPreferences flag off the main thread if present.
            val legacyAsked =
                try {
                    appContext
                        .getSharedPreferences(LEGACY_NOTIF_PREFS, Context.MODE_PRIVATE)
                        .getBoolean(LEGACY_ASKED_KEY, false)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.status(TAG, "Failed to read legacy notification preference", expected)
                    false
                }
            if (legacyAsked) {
                markAskedNotifications()
            }
            legacyAsked
        }

    /** Records that the contextual notification prompt has been shown. */
    suspend fun markAskedNotifications() {
        withContext(Dispatchers.IO) {
            try {
                appContext.taxiPrefsDataStore.edit { it[askedNotificationsKey] = true }
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.status(TAG, "Failed to persist taxi notification preference", expected)
            }
        }
    }

    /** Constants for [TaxiPrefs]. */
    companion object {
        private const val TAG = "TaxiPrefs"
        private const val LEGACY_NOTIF_PREFS = "taxi_notifications"
        private const val LEGACY_ASKED_KEY = "has_asked_notifications"
    }
}
