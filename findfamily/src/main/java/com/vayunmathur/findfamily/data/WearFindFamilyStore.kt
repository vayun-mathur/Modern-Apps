package com.vayunmathur.findfamily.data

import android.content.Context
import com.vayunmathur.findfamily.service.FindFamilyTileService
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.weartiles.MaTileService
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/**
 * The watch's local truth: the last phone snapshot, persisted atomically as
 * JSON in app-private storage so people read fully offline (phone absent,
 * process cold-started) — labelled stale by age, never as live data.
 * Out-of-order snapshots older than the last applied [WearFindFamilySnapshot.generatedAtMillis]
 * are ignored.
 */
class WearFindFamilyStore internal constructor(
    filesDir: File,
    private val onSnapshotApplied: () -> Unit = {},
) {
    private constructor(context: Context) : this(
        filesDir = context.filesDir,
        onSnapshotApplied = {
            runCatching { MaTileService.requestUpdate(context, FindFamilyTileService::class.java) }
            com.vayunmathur.findfamily.sync.WearLinkBridge.publishWatchState(context)
        },
    )

    /** Singleton accessor for [WearFindFamilyStore]. */
    companion object {
        private const val TAG = "WearFindFamilyStore"

        @Volatile
        private var instance: WearFindFamilyStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearFindFamilyStore = instance ?: synchronized(this) {
            instance ?: WearFindFamilyStore(context.applicationContext).also { instance = it }
        }
    }

    private val lock = Any()
    private val snapshotFile = File(filesDir, "wear-findfamily-snapshot.json")

    private val _snapshot = MutableStateFlow(loadSnapshot())
    /** Last snapshot from the phone; empty until the first sync. */
    val snapshot: StateFlow<WearFindFamilySnapshot> = _snapshot.asStateFlow()

    private var lastGeneratedAtMillis: Long = _snapshot.value.generatedAtMillis

    private val _connected = MutableStateFlow(false)
    /** Last known conduit link state, for offline honesty in the UI. */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    fun setConnected(connected: Boolean) {
        _connected.value = connected
    }

    fun setSnapshot(snapshot: WearFindFamilySnapshot): Boolean {
        val updated = synchronized(lock) {
            if (snapshot.generatedAtMillis < lastGeneratedAtMillis) return@synchronized false
            lastGeneratedAtMillis = snapshot.generatedAtMillis
            _snapshot.value = snapshot
            if (!AtomicJsonFile.writeTextAtomic(snapshotFile, WearFindFamilyProtocol.json.encodeToString(snapshot))) {
                Log.status(TAG, "persist snapshot failed")
            }
            true
        }
        if (updated) onSnapshotApplied()
        return updated
    }

    private fun loadSnapshot(): WearFindFamilySnapshot {
        if (!snapshotFile.exists()) return WearFindFamilySnapshot()
        return runCatching {
            WearFindFamilyProtocol.json.decodeFromString<WearFindFamilySnapshot>(snapshotFile.readText())
        }.onFailure { e ->
            Log.status(TAG, "corrupt wear snapshot; recovering with empty snapshot", e)
        }.getOrDefault(WearFindFamilySnapshot())
    }
}
