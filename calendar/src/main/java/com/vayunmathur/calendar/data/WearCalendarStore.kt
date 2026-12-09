package com.vayunmathur.calendar.data

import android.content.Context
import com.vayunmathur.calendar.service.CalendarTileService
import com.vayunmathur.calendar.sync.WearLinkBridge
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.weartiles.MaTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * The watch's local truth: the last snapshot the phone published, persisted
 * atomically as JSON in app-private storage so the UI renders offline (phone
 * absent, process cold-started) from whatever it already has.
 */
class WearCalendarStore internal constructor(
    private val context: Context,
    private val snapshotFile: File,
    private val onSnapshotChanged: (WearCalendarSnapshot, Boolean) -> Unit,
) {

    /** Holds singleton access. */
    companion object {
        private const val TAG = "WearCalendarStore"
        internal const val SNAPSHOT_FILE_NAME = "wear-calendar-snapshot.json"

        @Volatile
        private var instance: WearCalendarStore? = null

        /** The process-wide store (listener service and UI must agree on one). */
        fun get(context: Context): WearCalendarStore = instance ?: synchronized(this) {
            instance ?: createDefault(context.applicationContext).also { instance = it }
        }

        private fun createDefault(appContext: Context): WearCalendarStore =
            WearCalendarStore(
                context = appContext,
                snapshotFile = File(appContext.filesDir, SNAPSHOT_FILE_NAME),
                onSnapshotChanged = { _, publishState ->
                    MaTileService.requestUpdate(appContext, CalendarTileService::class.java)
                    if (publishState) {
                        get(appContext).publishWatchState()
                    }
                },
            )
    }

    private val lock = Any()
    private val _snapshot = MutableStateFlow(loadSnapshot())

    /** Last snapshot from the phone; empty until the first sync. */
    val snapshot: StateFlow<WearCalendarSnapshot> = _snapshot.asStateFlow()

    /**
     * Replace the stored snapshot (WearLink data item from the phone) when its
     * [WearCalendarSnapshot.generatedAtMillis] is not older than the currently
     * stored snapshot, persist atomically, and tell the phone it landed.
     *
     * Returns `true` when accepted, `false` when a stale older snapshot was ignored.
     */
    fun setSnapshot(snapshot: WearCalendarSnapshot): Boolean {
        val accepted = synchronized(lock) {
            val current = _snapshot.value
            if (current.generatedAtMillis > 0L && snapshot.generatedAtMillis < current.generatedAtMillis) {
                return false
            }
            _snapshot.value = snapshot
            val persisted = AtomicJsonFile.writeTextAtomic(
                snapshotFile,
                WearCalendarProtocol.json.encodeToString(snapshot),
            )
            if (!persisted) {
                Log.status(TAG, "persist snapshot failed")
            }
            true
        }
        if (accepted) {
            onSnapshotChanged(snapshot, true)
        }
        return accepted
    }

    /**
     * Optimistically remove one occurrence locally after a watch delete op has been
     * accepted by the conduit. Keeps [WearCalendarSnapshot.generatedAtMillis] intact
     * so the phone's subsequent authoritative snapshot is still accepted.
     */
    fun removeOccurrence(eventId: Long, startMillis: Long): Boolean {
        val updated = synchronized(lock) {
            val current = _snapshot.value
            val remaining = current.events.filterNot {
                it.eventId == eventId && it.startMillis == startMillis
            }
            if (remaining.size == current.events.size) return false
            val next = current.copy(events = remaining)
            _snapshot.value = next
            val persisted = AtomicJsonFile.writeTextAtomic(
                snapshotFile,
                WearCalendarProtocol.json.encodeToString(next),
            )
            if (!persisted) {
                Log.status(TAG, "persist snapshot after local delete failed")
            }
            next
        }
        onSnapshotChanged(updated, false)
        return true
    }

    /** Publish what this watch is rendering from, so the phone can show last-sync truth. */
    fun publishWatchState() {
        WearLinkBridge.publishWatchState(context, _snapshot.value)
    }

    private fun loadSnapshot(): WearCalendarSnapshot = runCatching {
        WearCalendarProtocol.json.decodeFromString<WearCalendarSnapshot>(snapshotFile.readText())
    }.getOrDefault(WearCalendarSnapshot())
}
