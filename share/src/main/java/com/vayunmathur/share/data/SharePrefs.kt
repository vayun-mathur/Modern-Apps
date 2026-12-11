package com.vayunmathur.share.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException

private const val TAG = "SharePrefs"

/**
 * Single preferences owner for `:share`.
 *
 * Delegates to [DataStoreUtils] (which installs a `ReplaceFileCorruptionHandler`
 * falling back to empty preferences on disk corruption) and additionally guards
 * read/write calls so corrupt or unreadable storage falls back to documented
 * defaults instead of crashing background receivers or the Quick Settings tile.
 */
object SharePrefs {
    /** Persisted on/off switch, owned by the Quick Settings tile (default off). */
    const val RECEIVE_ENABLED_KEY = "share_receive_enabled"

    /** Documented default when the key is unset or storage is corrupted. */
    const val DEFAULT_RECEIVE_ENABLED = false

    // Broad catch is deliberate: DataStore I/O can surface IOException or runtime
    // storage errors on corrupt/unavailable user storage; recover to default.
    @Suppress("TooGenericExceptionCaught")
    suspend fun isReceiveEnabled(context: Context): Boolean =
        try {
            DataStoreUtils.getInstance(context).getBooleanAwait(RECEIVE_ENABLED_KEY, DEFAULT_RECEIVE_ENABLED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "failed to read $RECEIVE_ENABLED_KEY; using default $DEFAULT_RECEIVE_ENABLED", e)
            DEFAULT_RECEIVE_ENABLED
        }

    // Broad catch is deliberate: persist failure must log rather than crash a
    // Quick Settings tile or foreground service action.
    @Suppress("TooGenericExceptionCaught")
    suspend fun setReceiveEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        try {
            DataStoreUtils.getInstance(context).setBoolean(RECEIVE_ENABLED_KEY, enabled)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "failed to persist $RECEIVE_ENABLED_KEY=$enabled", e)
        }
    }
}
