package com.vayunmathur.weather.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.weather.WearWeatherProtocol
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.weather.service.WeatherTileService
import com.vayunmathur.weather.sync.WearLinkBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.io.File

/** Persistent store for the watch's locally synced [WearWeatherSnapshot]. */
class WearWeatherStore internal constructor(
    private val file: File,
    private val onUpdated: (WearWeatherSnapshot) -> Unit,
    private val onPublishWatchState: (WearWeatherSnapshot) -> Unit,
) {
    private constructor(context: Context) : this(
        file = File(context.filesDir, FILE_NAME),
        onUpdated = { MaTileService.requestUpdate(context, WeatherTileService::class.java) },
        onPublishWatchState = { snap -> WearLinkBridge.publishWatchState(context, snap) },
    )

    /** Singleton accessor and storage constants for [WearWeatherStore]. */
    companion object {
        private const val TAG = "WearWeatherStore"
        private const val FILE_NAME = "wear-weather-snapshot.json"

        @Volatile
        private var instance: WearWeatherStore? = null

        fun get(c: Context): WearWeatherStore =
            instance ?: synchronized(this) {
                instance ?: WearWeatherStore(c.applicationContext).also { instance = it }
            }
    }

    private val lock = Any()
    private val _snapshot = MutableStateFlow(load())
    val snapshot: StateFlow<WearWeatherSnapshot> = _snapshot.asStateFlow()

    /**
     * Applies [s] if its [WearWeatherSnapshot.generatedAtMillis] is not older
     * than the currently stored snapshot, persisting atomically so memory and
     * disk stay consistent. Returns `true` if applied, `false` if rejected.
     */
    fun setSnapshot(s: WearWeatherSnapshot): Boolean {
        val applied =
            synchronized(lock) {
                val current = _snapshot.value
                if (s.generatedAtMillis < current.generatedAtMillis) {
                    return false
                }
                _snapshot.value = s
                val encoded = WearWeatherProtocol.json.encodeToString(s)
                if (!AtomicJsonFile.writeTextAtomic(file, encoded)) {
                    Log.status(TAG, "persist failed")
                }
                s
            }
        onUpdated(applied)
        onPublishWatchState(applied)
        return true
    }

    fun publishWatchState() {
        val current = synchronized(lock) { _snapshot.value }
        onPublishWatchState(current)
    }

    private fun load(): WearWeatherSnapshot =
        runCatching {
            if (!file.exists()) return WearWeatherSnapshot()
            WearWeatherProtocol.json.decodeFromString<WearWeatherSnapshot>(file.readText())
        }.getOrDefault(WearWeatherSnapshot())
}
