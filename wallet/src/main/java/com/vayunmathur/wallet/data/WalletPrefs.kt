package com.vayunmathur.wallet.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val TAG = "WalletPrefs"

private val Context.walletDataStore by preferencesDataStore(
    name = "wallet_prefs",
    corruptionHandler =
        ReplaceFileCorruptionHandler { err ->
            Log.status(TAG, "wallet prefs corrupted, resetting to defaults", err)
            emptyPreferences()
        },
)

/**
 * Single DataStore preferences owner for `:wallet`.
 * Recovers from corruption with documented defaults (`autoMaxBrightness = true`,
 * `hideExpired = false`).
 */
class WalletPrefs private constructor(
    context: Context,
) {
    private val store = context.applicationContext.walletDataStore

    private val safeData: Flow<Preferences> =
        store.data.catch { err ->
            if (err is IOException) {
                Log.status(TAG, "failed reading wallet prefs, using defaults", err)
                emit(emptyPreferences())
            } else {
                throw err
            }
        }

    /** Automatically boost screen brightness on barcode detail screens (default: true). */
    val autoMaxBrightness: Flow<Boolean> = safeData.map { it[KEY_AUTO_MAX_BRIGHTNESS] ?: true }

    /** Hide expired passes from the main list unless the Expired filter is chosen (default: false). */
    val hideExpired: Flow<Boolean> = safeData.map { it[KEY_HIDE_EXPIRED] ?: false }

    /** Require biometric or device-credential unlock for the Identity tab when enrolled (default: true). */
    val lockIdentityTab: Flow<Boolean> = safeData.map { it[KEY_LOCK_IDENTITY_TAB] ?: true }

    suspend fun setAutoMaxBrightness(enabled: Boolean) {
        store.edit { it[KEY_AUTO_MAX_BRIGHTNESS] = enabled }
    }

    suspend fun setHideExpired(hidden: Boolean) {
        store.edit { it[KEY_HIDE_EXPIRED] = hidden }
    }

    suspend fun setLockIdentityTab(enabled: Boolean) {
        store.edit { it[KEY_LOCK_IDENTITY_TAB] = enabled }
    }

    /** Preference keys and singleton accessor. */
    companion object {
        private val KEY_AUTO_MAX_BRIGHTNESS = booleanPreferencesKey("auto_max_brightness")
        private val KEY_HIDE_EXPIRED = booleanPreferencesKey("hide_expired")
        private val KEY_LOCK_IDENTITY_TAB = booleanPreferencesKey("lock_identity_tab")

        @Volatile private var instance: WalletPrefs? = null

        fun get(context: Context): WalletPrefs =
            instance ?: synchronized(this) {
                instance ?: WalletPrefs(context).also { instance = it }
            }
    }
}
