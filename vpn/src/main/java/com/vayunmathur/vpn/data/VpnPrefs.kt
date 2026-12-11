package com.vayunmathur.vpn.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Single preferences owner for `:vpn`.
 *
 * Wraps the app's DataStore (`files/datastore_default.preferences_pb`, which
 * installs a `ReplaceFileCorruptionHandler` returning empty preferences) and
 * recovers from read/type corruption with documented defaults (`emptySet()`).
 * No WireGuard keys or secrets are stored here.
 */
object VpnPrefs {
    private const val TAG = "VpnPrefs"

    /** DataStore key holding the split-tunnel bypassed package allowlist. */
    const val BYPASS_PACKAGES_KEY: String = "bypass_packages"

    /** Observes the sanitized set of bypassed package names, recovering to `emptySet()` on corruption. */
    fun bypassPackagesFlow(context: Context): Flow<Set<String>> =
        DataStoreUtils
            .getInstance(context)
            .stringSetFlow(BYPASS_PACKAGES_KEY)
            .map(::sanitizePackages)
            .catch { error ->
                Log.error(TAG, "Bypass list read failed; recovering to empty default", error)
                emit(emptySet())
            }

    /** Awaits DataStore hydration and returns the sanitized bypassed package set, or `emptySet()` on corruption. */
    suspend fun loadBypassPackages(context: Context): Set<String> =
        try {
            sanitizePackages(DataStoreUtils.getInstance(context).getStringSetAwait(BYPASS_PACKAGES_KEY))
        } catch (expected: IOException) {
            Log.error(TAG, "Bypass list load failed; recovering to empty default", expected)
            emptySet()
        } catch (expected: ClassCastException) {
            Log.error(TAG, "Bypass list type mismatch; recovering to empty default", expected)
            emptySet()
        } catch (expected: IllegalStateException) {
            Log.error(TAG, "Bypass list unavailable; recovering to empty default", expected)
            emptySet()
        }

    /** Adds or removes [packageName] from the persisted split-tunnel bypass list. */
    fun setBypassed(
        context: Context,
        packageName: String,
        bypassed: Boolean,
    ) {
        val cleaned = packageName.trim()
        if (cleaned.isEmpty()) return
        val ds = DataStoreUtils.getInstance(context)
        if (bypassed) {
            ds.addStringToSet(BYPASS_PACKAGES_KEY, cleaned)
        } else {
            ds.removeStringFromSet(BYPASS_PACKAGES_KEY, cleaned)
        }
    }

    /** Drops blank or control-character-corrupted package entries from a persisted set. */
    internal fun sanitizePackages(raw: Set<String>): Set<String> =
        raw
            .asSequence()
            .map { it.trim() }
            .filter { pkg -> pkg.isNotEmpty() && pkg.none { it.isISOControl() || it.isWhitespace() } }
            .toSet()
}
