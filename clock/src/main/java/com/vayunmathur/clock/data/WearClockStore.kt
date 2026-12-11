package com.vayunmathur.clock.data

import android.content.Context
import android.os.UserManager
import com.vayunmathur.clock.domain.ArmFailureRecord
import com.vayunmathur.clock.domain.ArmedAlarmRecord
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.domain.WatchStopwatch
import com.vayunmathur.clock.domain.WatchTimer
import com.vayunmathur.clock.service.ClockTileService
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.clock.WearClockProtocol
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.weartiles.MaTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

/** Everything the watch persists, in one JSON document in device-protected app storage. */
@Serializable
data class WearClockPersisted(
    val snapshot: WearClockSnapshot = WearClockSnapshot(),
    /** Proof of successful watch-local armings; absence means display-only. */
    val armedRecords: List<ArmedAlarmRecord> = emptyList(),
    val armFailures: List<ArmFailureRecord> = emptyList(),
    /** Active watch-local snoozes; preserved across one-shot post-fire disable and reboot. */
    val armedSnoozes: List<ArmedSnoozeRecord> = emptyList(),
    /** Snapshot generation that [firedOneShotAlarmIds] applies to. */
    val firedOneShotSnapshotGeneration: Long = 0L,
    /** One-shot alarm IDs already fired on this watch for [firedOneShotSnapshotGeneration]. */
    val firedOneShotAlarmIds: Set<Long> = emptySet(),
    /** Watch-native timers (never from the phone). */
    val timers: List<WatchTimer> = emptyList(),
    /** Watch-native stopwatch. */
    val stopwatch: WatchStopwatch = WatchStopwatch(),
) {
    /** Fired one-shot alarm IDs that belong to [snapshotGeneration], or empty for another generation. */
    fun firedOneShotIdsFor(snapshotGeneration: Long): Set<Long> =
        if (firedOneShotSnapshotGeneration == snapshotGeneration) firedOneShotAlarmIds else emptySet()
}

/**
 * The watch's local truth: the last phone snapshot, the arming proof for its
 * alarms, active snoozes, and the watch-native timer/stopwatch state — persisted
 * atomically in device-protected storage so every screen and Direct Boot alarm
 * restore works offline (phone absent, pre-unlock, process cold-started).
 */
class WearClockStore private constructor(
    private val context: Context,
) {
    /** Singleton holder and file constants for [WearClockStore]. */
    companion object {
        private const val TAG = "WearClockStore"
        private const val FILE_NAME = "wear-clock.json"

        @Volatile
        private var instance: WearClockStore? = null

        /** The process-wide store (bridge, receivers and UI must agree on one). */
        fun get(context: Context): WearClockStore {
            val appContext = context.applicationContext
            val existing = instance
            if (existing != null && existing.context === appContext) return existing
            return synchronized(this) {
                val again = instance
                if (again != null && again.context === appContext) {
                    again
                } else {
                    WearClockStore(appContext).also { instance = it }
                }
            }
        }

        internal fun resetForTest() {
            synchronized(this) {
                instance = null
            }
        }
    }

    private val dpContext: Context = context.createDeviceProtectedStorageContext()
    internal val file: File = File(dpContext.filesDir, FILE_NAME)
    private val legacyCredentialFile: File = File(context.filesDir, FILE_NAME)

    @Volatile
    private var migratedFromCredentialStorage = false

    private val _state: MutableStateFlow<WearClockPersisted>

    init {
        migrateFromCredentialStorageIfUnlocked()
        _state = MutableStateFlow(load())
    }

    /** All persisted watch clock state. */
    val state: StateFlow<WearClockPersisted> = _state.asStateFlow()

    /**
     * If the process first booted while locked (Direct Boot) before the legacy
     * credential-encrypted store could be migrated, run migration once unlocked
     * and reload state if the legacy file supplied data.
     */
    @Synchronized
    fun ensureMigratedIfUnlocked() {
        if (migratedFromCredentialStorage) return
        if (migrateFromCredentialStorageIfUnlocked()) {
            _state.value = load()
        }
    }

    /**
     * Replace the phone snapshot (WearLink data item) unless strictly older than
     * the persisted generation. Returns `true` when accepted.
     */
    fun setSnapshot(snapshot: WearClockSnapshot): Boolean {
        var accepted = false
        update { current ->
            if (snapshot.generatedAtMillis < current.snapshot.generatedAtMillis) {
                return@update current
            }
            accepted = true
            if (snapshot.generatedAtMillis > current.snapshot.generatedAtMillis) {
                current.copy(
                    snapshot = snapshot,
                    firedOneShotSnapshotGeneration = snapshot.generatedAtMillis,
                    firedOneShotAlarmIds = emptySet(),
                )
            } else {
                current.copy(snapshot = snapshot)
            }
        }
        if (accepted) {
            requestTileUpdate()
        }
        return accepted
    }

    /** Record the outcome of reconciling the snapshot against AlarmManager. */
    fun setArming(
        armed: List<ArmedAlarmRecord>,
        failures: List<ArmFailureRecord>,
        armedSnoozes: List<ArmedSnoozeRecord>? = null,
    ) {
        update { current ->
            current.copy(
                armedRecords = armed,
                armFailures = failures,
                armedSnoozes = armedSnoozes ?: current.armedSnoozes,
            )
        }
        requestTileUpdate()
    }

    fun upsertSnooze(snooze: ArmedSnoozeRecord) {
        update { persisted ->
            persisted.copy(
                armedSnoozes =
                    (persisted.armedSnoozes.filterNot { it.alarmId == snooze.alarmId } + snooze)
                        .sortedBy { it.triggerMillis },
            )
        }
        requestTileUpdate()
    }

    fun removeSnooze(alarmId: Long) {
        var removed = false
        update { persisted ->
            val filtered = persisted.armedSnoozes.filterNot { it.alarmId == alarmId }
            removed = filtered.size != persisted.armedSnoozes.size
            persisted.copy(armedSnoozes = filtered)
        }
        if (removed) {
            requestTileUpdate()
        }
    }

    fun upsertTimer(timer: WatchTimer) {
        update { persisted ->
            persisted.copy(
                timers =
                    (persisted.timers.filterNot { it.id == timer.id } + timer)
                        .sortedBy { it.id },
            )
        }
    }

    fun removeTimer(id: Long) {
        update { persisted -> persisted.copy(timers = persisted.timers.filterNot { it.id == id }) }
    }

    fun setStopwatch(stopwatch: WatchStopwatch) {
        update { it.copy(stopwatch = stopwatch) }
    }

    /** Trigger a Wear Tile refresh (safe no-op if unavailable or during Direct Boot). */
    fun requestTileUpdate() {
        runCatching { MaTileService.requestUpdate(context, ClockTileService::class.java) }
    }

    /** Atomically transform and persist the watch clock state. */
    @Synchronized
    fun update(transform: (WearClockPersisted) -> WearClockPersisted): WearClockPersisted {
        val previous = _state.value
        val next = transform(previous)
        if (next == previous) return previous
        _state.value = next
        val ok =
            runCatching {
                AtomicJsonFile.writeTextAtomic(file, WearClockProtocol.json.encodeToString(next))
            }.onFailure { Log.status(TAG, "persist failed: ${it.message}") }.getOrDefault(false)
        if (!ok) {
            Log.status(TAG, "atomic persist failed for ${file.name}")
        }
        return next
    }

    private fun migrateFromCredentialStorageIfUnlocked(): Boolean {
        val userManager = context.getSystemService(UserManager::class.java)
        val unlocked = userManager == null || userManager.isUserUnlocked
        if (!unlocked) return false
        migratedFromCredentialStorage = true
        val samePath =
            runCatching { legacyCredentialFile.canonicalFile == file.canonicalFile }
                .getOrDefault(legacyCredentialFile.absoluteFile == file.absoluteFile)
        if (samePath || file.exists() || !legacyCredentialFile.exists()) return false
        return runCatching {
            val content = legacyCredentialFile.readText()
            if (AtomicJsonFile.writeTextAtomic(file, content)) {
                legacyCredentialFile.delete()
                true
            } else {
                false
            }
        }.onFailure { Log.status(TAG, "direct-boot migration failed: ${it.message}") }
            .getOrDefault(false)
    }

    private fun load(): WearClockPersisted =
        runCatching {
            if (!file.exists()) return WearClockPersisted()
            WearClockProtocol.json.decodeFromString<WearClockPersisted>(file.readText())
        }.onFailure { error ->
            Log.error(TAG, "Failed to decode ${file.name}; resetting to defaults", error)
        }.getOrDefault(WearClockPersisted())
}
