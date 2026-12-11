package com.vayunmathur.findfamily.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/**
 * Phone-side latest fix from the paired watch companion, received over the
 * conduit ([WearFindFamilyProtocol.WATCH_LOCATION_PATH]). Persisted atomically
 * as JSON so the tracking service can merge it after a process restart. This
 * is the same member's companion device — never a separate person row.
 */
class WatchDeviceLocationStore internal constructor(
    filesDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private constructor(context: Context) : this(context.filesDir)

    /** Singleton accessor for [WatchDeviceLocationStore]. */
    companion object {
        private const val TAG = "WatchDeviceLocationStore"

        @Volatile
        private var instance: WatchDeviceLocationStore? = null

        fun get(context: Context): WatchDeviceLocationStore = instance ?: synchronized(this) {
            instance ?: WatchDeviceLocationStore(context.applicationContext).also { instance = it }
        }
    }

    private val lock = Any()
    private val file = File(filesDir, "watch-device-location.json")
    private val _latest = MutableStateFlow(load())
    val latest: StateFlow<WearWatchLocation?> = _latest.asStateFlow()

    fun set(location: WearWatchLocation, nowMillis: Long = clock()): Boolean {
        val clamped = if (location.updatedAtMillis > nowMillis) {
            location.copy(updatedAtMillis = nowMillis)
        } else {
            location
        }
        synchronized(lock) {
            if (clamped.updatedAtMillis <= (_latest.value?.updatedAtMillis ?: 0L)) return false
            _latest.value = clamped
            if (!AtomicJsonFile.writeTextAtomic(file, WearFindFamilyProtocol.json.encodeToString(clamped))) {
                Log.status(TAG, "persist failed")
            }
            return true
        }
    }

    private fun load(): WearWatchLocation? {
        if (!file.exists()) return null
        return runCatching {
            WearFindFamilyProtocol.json.decodeFromString<WearWatchLocation>(file.readText())
        }.onFailure { e ->
            Log.status(TAG, "corrupt watch device location; recovering with null", e)
        }.getOrNull()
    }
}
