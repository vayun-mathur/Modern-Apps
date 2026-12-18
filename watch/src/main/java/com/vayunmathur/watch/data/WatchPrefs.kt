package com.vayunmathur.watch.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow

/**
 * Single preferences owner for the Watch phone app. Backed by
 * [DataStoreUtils] (which recovers from file corruption with empty defaults);
 * tracks whether initial watch bootstrap has completed so the conduit
 * service waits to start its first RFCOMM dial until the watch app is
 * installed.
 */
object WatchPrefs {
    private const val KEY_SETUP_COMPLETE = "watch_setup_complete"

    fun isSetupComplete(context: Context): Flow<Boolean> =
        DataStoreUtils.getInstance(context).booleanFlow(KEY_SETUP_COMPLETE, false)

    suspend fun isSetupCompleteAwait(context: Context): Boolean =
        DataStoreUtils.getInstance(context).getBooleanAwait(KEY_SETUP_COMPLETE, false)

    suspend fun markSetupComplete(context: Context) {
        DataStoreUtils.getInstance(context).setBoolean(KEY_SETUP_COMPLETE, true)
    }
}
