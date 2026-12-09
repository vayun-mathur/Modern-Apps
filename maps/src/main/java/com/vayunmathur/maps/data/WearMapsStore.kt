package com.vayunmathur.maps.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.maps.WearPosition
import com.vayunmathur.library.wearlink.maps.WearRouteState
import com.vayunmathur.library.wearlink.maps.WearWatchState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/**
 * The watch's local truth: the last region snapshot, route overlay and
 * position, persisted atomically as JSON in app-private storage so the map
 * renders fully offline (phone absent, process cold-started). Incoming
 * payloads older than the currently applied timestamp are ignored, and an
 * inactive [WearRouteState] clears the overlay and is not kept.
 */
class WearMapsStore internal constructor(
    filesDir: File,
    private val onWatchStateChanged: () -> Unit = {},
) {

    private constructor(context: Context) : this(
        filesDir = context.filesDir,
        onWatchStateChanged = {
            com.vayunmathur.maps.sync.WearLinkBridge.publishWatchState(context)
        },
    )

    companion object {
        private const val TAG = "WearMapsStore"

        @Volatile
        private var instance: WearMapsStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearMapsStore = instance ?: synchronized(this) {
            instance ?: WearMapsStore(context.applicationContext).also { instance = it }
        }
    }

    private val lock = Any()
    private val regionFile = File(filesDir, "wear-maps-region.json")
    private val routeFile = File(filesDir, "wear-maps-route.json")
    private val positionFile = File(filesDir, "wear-maps-position.json")

    private val _snapshot = MutableStateFlow(loadSnapshot())
    val snapshot: StateFlow<WearMapSnapshot?> = _snapshot.asStateFlow()

    private val _route = MutableStateFlow(loadRoute())
    /** Active route overlay, or null when no navigation (cleared routes stay cleared). */
    val route: StateFlow<WearRouteState?> = _route.asStateFlow()

    private val _position = MutableStateFlow(loadPosition())
    val position: StateFlow<WearPosition?> = _position.asStateFlow()

    private var lastSnapshotAtMillis: Long = _snapshot.value?.generatedAtMillis ?: 0L
    private var lastRouteAtMillis: Long = _route.value?.generatedAtMillis ?: 0L
    private var lastPositionAtMillis: Long = _position.value?.atMillis ?: 0L

    fun setSnapshot(snapshot: WearMapSnapshot) {
        val updated = synchronized(lock) {
            if (snapshot.generatedAtMillis < lastSnapshotAtMillis) return@synchronized false
            lastSnapshotAtMillis = snapshot.generatedAtMillis
            _snapshot.value = snapshot
            persist(regionFile, WearMapsProtocol.json.encodeToString(snapshot))
            true
        }
        if (updated) onWatchStateChanged()
    }

    /** Applies a route state; `active=false` clears the overlay (route ended). */
    fun setRoute(state: WearRouteState) {
        val updated = synchronized(lock) {
            if (state.generatedAtMillis < lastRouteAtMillis) return@synchronized false
            lastRouteAtMillis = state.generatedAtMillis
            val applied = com.vayunmathur.maps.domain.wearApplyRouteState(_route.value, state)
            _route.value = applied
            if (applied == null) {
                runCatching { routeFile.delete() }
            } else {
                persist(routeFile, WearMapsProtocol.json.encodeToString(applied))
            }
            true
        }
        if (updated) onWatchStateChanged()
    }

    fun setPosition(position: WearPosition) {
        synchronized(lock) {
            if (position.atMillis < lastPositionAtMillis) return
            lastPositionAtMillis = position.atMillis
            _position.value = position
            persist(positionFile, WearMapsProtocol.json.encodeToString(position))
        }
    }

    /** The watch-state document the bridge republishes on connect. */
    fun watchState(): WearWatchState = synchronized(lock) {
        WearWatchState(
            appliedGeneratedAtMillis = _snapshot.value?.generatedAtMillis ?: 0L,
            hasRegion = _snapshot.value != null,
            routeActive = _route.value?.active == true,
        )
    }

    private fun loadSnapshot(): WearMapSnapshot? = runCatching {
        WearMapsProtocol.json.decodeFromString<WearMapSnapshot>(regionFile.readText())
    }.getOrNull()

    private fun loadRoute(): WearRouteState? = runCatching {
        WearMapsProtocol.json.decodeFromString<WearRouteState>(routeFile.readText())
    }.getOrNull()?.takeIf { it.active }

    private fun loadPosition(): WearPosition? = runCatching {
        WearMapsProtocol.json.decodeFromString<WearPosition>(positionFile.readText())
    }.getOrNull()

    private fun persist(file: File, text: String) {
        if (!AtomicJsonFile.writeTextAtomic(file, text)) {
            Log.status(TAG, "persist ${file.name} failed")
        }
    }
}
