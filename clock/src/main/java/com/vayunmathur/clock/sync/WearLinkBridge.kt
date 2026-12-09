package com.vayunmathur.clock.sync

import android.content.Context
import android.os.UserManager
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.armedAndDisplayOnlyCounts
import com.vayunmathur.clock.platform.WatchAlarmScheduler
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.clock.WearClockProtocol
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.clock.WearClockWatchState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Clock: snapshot data items
 * land in [WearClockStore], are immediately reconciled against the watch's
 * own AlarmManager (that reconciliation — not the snapshot's `enabled`
 * flag — decides what the UI calls armed), watch state goes back as a
 * data item, and request-sync is a message. Transport is
 * `WearLinkClientNode` (Messenger to the Watch app's conduit service);
 * this app owns no RFCOMM link. Delivery is bound to this process being
 * alive; there is no Play-services listener service.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val snapshotMutex = Mutex()

    @Volatile
    private var node: WearLinkClientNode? = null

    @Volatile
    private var nodeContext: Context? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        val existing = node
        if (existing != null && nodeContext === appContext) return existing
        return synchronized(this) {
            val again = node
            if (again != null && nodeContext === appContext) {
                again
            } else {
                create(appContext).also {
                    node = it
                    nodeContext = appContext
                }
            }
        }
    }

    internal fun resetForTest() {
        synchronized(this) {
            node?.stop()
            node = null
            nodeContext = null
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                if (path != WearClockProtocol.SNAPSHOT_PATH) return
                val snapshot = runCatching {
                    WearClockProtocol.json.decodeFromString<WearClockSnapshot>(
                        body.decodeToString(),
                    )
                }.getOrNull()
                if (snapshot == null) {
                    Log.status(TAG, "ignoring malformed snapshot")
                    return
                }
                scope.launch { applySnapshot(context, snapshot) }
            }
        }
        // Conduit appId = first path segment of the clock paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val client = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearClockProtocol.SNAPSHOT_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    publishWatchStateNow(context, client)
                    if (WearClockStore.get(context).state.value.snapshot.generatedAtMillis == 0L) {
                        client.sendMessage(WearClockProtocol.REQUEST_SYNC_PATH, ByteArray(0))
                    }
                }
                wasConnected = connected
            }
        }
        client.start()
        return client
    }

    /**
     * Store the snapshot (rejecting strictly older generations), reconcile
     * alarms & snoozes against AlarmManager under a [Mutex], and report back.
     * Returns `false` if the snapshot was rejected as stale.
     */
    suspend fun applySnapshot(context: Context, snapshot: WearClockSnapshot): Boolean =
        snapshotMutex.withLock {
            val store = WearClockStore.get(context)
            val current = store.state.value
            if (snapshot.generatedAtMillis < current.snapshot.generatedAtMillis) {
                Log.status(
                    TAG,
                    "ignoring stale snapshot ${snapshot.generatedAtMillis} < ${current.snapshot.generatedAtMillis}",
                )
                return@withLock false
            }
            val previousArmedIds = current.armedRecords.map { it.alarmId }
            val firedOneShotIds = current.firedOneShotIdsFor(snapshot.generatedAtMillis)
            if (!store.setSnapshot(snapshot)) return@withLock false
            val result = WatchAlarmScheduler.reconcile(
                context = context,
                snapshot = snapshot,
                previouslyArmedIds = previousArmedIds,
                nowMillis = System.currentTimeMillis(),
                activeSnoozes = current.armedSnoozes,
                firedOneShotIds = firedOneShotIds,
            )
            store.setArming(result.armed, result.failures, result.armedSnoozes)
            publishWatchState(context)
            true
        }

    /** Re-run arming for the stored snapshot (e.g. after exact-alarm access returns). */
    fun rearmFromStore(context: Context) {
        scope.launch {
            val snapshot = WearClockStore.get(context).state.value.snapshot
            applySnapshot(context, snapshot)
        }
    }

    /**
     * Publish the watch's current applied snapshot & arming counts once the
     * conduit binding is ready. No-op while the device is still locked in
     * Direct Boot (conduit host is unavailable pre-unlock).
     */
    fun publishWatchState(context: Context) {
        if (!isUserUnlocked(context)) return
        val appContext = context.applicationContext
        scope.launch {
            val client = get(appContext)
            if (!client.awaitBound()) return@launch
            publishWatchStateNow(appContext, client)
        }
    }

    private suspend fun publishWatchStateNow(context: Context, client: WearLinkClientNode) {
        val persisted = WearClockStore.get(context).state.value
        val (armedCount, displayOnlyCount) = armedAndDisplayOnlyCounts(
            persisted.snapshot.alarms,
            persisted.armedRecords,
            persisted.armFailures,
            System.currentTimeMillis(),
        )
        val state = WearClockWatchState(
            appliedGeneratedAtMillis = persisted.snapshot.generatedAtMillis,
            alarmCount = persisted.snapshot.alarms.size,
            armedCount = armedCount,
            displayOnlyCount = displayOnlyCount,
        )
        client.putData(
            WearClockProtocol.WATCH_STATE_PATH,
            WearClockProtocol.json.encodeToString(state).encodeToByteArray(),
        )
    }

    /** Ask the phone for a fresh snapshot; false when no session is live. */
    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearClockProtocol.REQUEST_SYNC_PATH, ByteArray(0))

    private fun isUserUnlocked(context: Context): Boolean {
        val userManager = context.getSystemService(UserManager::class.java)
        return userManager == null || userManager.isUserUnlocked
    }
}
