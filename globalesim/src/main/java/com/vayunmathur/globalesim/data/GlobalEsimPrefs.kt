package com.vayunmathur.globalesim.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.UUID

private const val TAG = "GlobalEsimPrefs"

private val Context.esimAccountDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "esim_account",
    corruptionHandler =
        ReplaceFileCorruptionHandler { error ->
            Log.error(TAG, "Account preferences file corrupted; resetting to defaults", error)
            emptyPreferences()
        },
)

/**
 * Single preferences owner for `:globalesim`.
 *
 * Only this class opens the app's DataStore (`esim_account.preferences_pb`)
 * and Stripe key cache SharedPreferences (`stripe_key`). Both recover from
 * corruption or read errors with documented defaults (`null` / newly minted
 * UUIDv4 for the account id, `null` for the publishable key) without ever
 * logging the anonymous account id.
 */
class GlobalEsimPrefs(
    private val context: Context,
) {
    private val store: DataStore<Preferences> get() = context.applicationContext.esimAccountDataStore

    /** Observes the stored anonymous account id, or null before first mint / after corruption reset. */
    val accountId: Flow<String?> =
        safeData().map { prefs -> prefs[KEY_ACCOUNT_ID]?.trim()?.takeIf { it.isNotEmpty() } }

    /**
     * Returns the existing anonymous account id, or atomically mints and
     * persists a new UUIDv4 inside `store.edit` so concurrent callers cannot
     * generate divergent ids.
     */
    suspend fun getOrCreateAccountId(): String {
        val existing = accountId.first()
        if (existing != null) return existing
        var resolved = ""
        store.edit { prefs ->
            val current = prefs[KEY_ACCOUNT_ID]?.trim()?.takeIf { it.isNotEmpty() }
            if (current != null) {
                resolved = current
            } else {
                val fresh = UUID.randomUUID().toString()
                prefs[KEY_ACCOUNT_ID] = fresh
                resolved = fresh
            }
        }
        return resolved
    }

    /** Replaces the account id with a SIM ID claimed from another phone. */
    suspend fun replaceAccountId(newId: String) {
        val cleaned = newId.trim()
        require(cleaned.isNotEmpty()) { "Account id must not be blank" }
        store.edit { it[KEY_ACCOUNT_ID] = cleaned }
    }

    /** Cached Stripe publishable key (`pk_...`), or null when absent or corrupted. */
    fun getCachedStripeKey(): String? {
        val prefs = openStripePrefs() ?: return null
        return try {
            prefs.getString(KEY_STRIPE_PUBLISHABLE, null)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (expected: ClassCastException) {
            Log.error(TAG, "Corrupt Stripe key cache type; clearing", expected)
            prefs.edit { remove(KEY_STRIPE_PUBLISHABLE) }
            null
        }
    }

    /** Persists or clears the cached Stripe publishable key (`pk_...`). */
    fun saveStripeKey(key: String) {
        val prefs = openStripePrefs() ?: return
        val cleaned = key.trim()
        prefs.edit {
            if (cleaned.isEmpty()) {
                remove(KEY_STRIPE_PUBLISHABLE)
            } else {
                putString(KEY_STRIPE_PUBLISHABLE, cleaned)
            }
        }
    }

    private fun openStripePrefs(): SharedPreferences? =
        try {
            context.applicationContext.getSharedPreferences(STRIPE_PREFS_NAME, Context.MODE_PRIVATE)
        } catch (expected: IllegalStateException) {
            Log.error(TAG, "Stripe key cache unavailable", expected)
            null
        } catch (expected: SecurityException) {
            Log.error(TAG, "Stripe key cache denied", expected)
            null
        }

    private fun safeData(): Flow<Preferences> =
        store.data.catch { error ->
            if (error is IOException) {
                Log.error(TAG, "Account preferences read failed; falling back to empty", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    /** Preference store names and keys. */
    companion object {
        private val KEY_ACCOUNT_ID = stringPreferencesKey("account_id")
        internal const val STRIPE_PREFS_NAME = "stripe_key"
        internal const val KEY_STRIPE_PUBLISHABLE = "publishable_key"
    }
}
