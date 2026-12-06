package com.vayunmathur.findfamily.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/**
 * Phone-side latest fix from the paired watch companion, received over the
 * conduit ([WearFindFamilyProtocol.WATCH_LOCATION_PATH]). Persisted as JSON
 * so the tracking service can merge it after a process restart. This is the
 * same member's companion device — never a separate person row.
 */
class WatchDeviceLocationStore private constructor(context: Context) {
    companion object {
        private const val TAG = "WatchDeviceLocationStore"

        @Volatile
        private var instance: WatchDeviceLocationStore? = null

        fun get(context: Context): WatchDeviceLocationStore = instance ?: synchronized(this) {
            instance ?: WatchDeviceLocationStore(context.applicationContext).also { instance = it }
        }
    }

    private val file = File(context.filesDir, "watch-device-location.json")
    private val _latest = MutableStateFlow(load())
    val latest: StateFlow<WearWatchLocation?> = _latest.asStateFlow()

    fun set(location: WearWatchLocation) {
        if (location.updatedAtMillis <= (_latest.value?.updatedAtMillis ?: 0L)) return
        _latest.value = location
        runCatching { file.writeText(WearFindFamilyProtocol.json.encodeToString(location)) }
            .onFailure { Log.status(TAG, "persist failed: ${it.message}") }
    }

    private fun load(): WearWatchLocation? = runCatching {
        WearFindFamilyProtocol.json.decodeFromString<WearWatchLocation>(file.readText())
    }.getOrNull()
}
