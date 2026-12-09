package com.vayunmathur.weather.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.weather.WearWatchState
import com.vayunmathur.library.wearlink.weather.WearWeatherProtocol
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.data.WearWeatherStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Weather: snapshot data items
 * land in [WearWeatherStore], watch state goes back as a data item, and
 * request-sync is a message. Transport is `WearLinkClientNode` (Messenger
 * to the Watch app's conduit service); this app owns no RFCOMM link.
 * Delivery is bound to this process being alive; there is no
 * Play-services listener service. With the Watch app absent the node
 * reports NotInstalled/Unavailable and the watch keeps rendering the
 * locally stored snapshot.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    internal const val STALE_SNAPSHOT_MS: Long = 15L * 60L * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null

    fun get(c: Context): WearLinkClientNode {
        val a = c.applicationContext
        val client = node ?: synchronized(this) { node ?: create(a).also { node = it } }
        client.start()
        return client
    }

    private fun create(c: Context): WearLinkClientNode {
        val listener =
            object : WearLinkListener {
                override fun onData(
                    path: String,
                    body: ByteArray,
                ) {
                    if (path != WearWeatherProtocol.SNAPSHOT_PATH) return
                    val snapshot =
                        runCatching {
                            WearWeatherProtocol.json.decodeFromString<WearWeatherSnapshot>(body.decodeToString())
                        }.getOrNull() ?: run {
                            Log.status(TAG, "malformed snapshot")
                            return
                        }
                    WearWeatherStore.get(c).setSnapshot(snapshot)
                }
            }
        // Conduit appId = first path segment of the weather paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val client =
            WearLinkClientNode(
                c,
                ConduitProtocol.routeKey(WearWeatherProtocol.SNAPSHOT_PATH),
                listener,
            )
        observeClientState(
            stateFlow = client.state,
            scope = scope,
            currentSnapshot = { WearWeatherStore.get(c).snapshot.value },
            onPublishWatchState = { snap -> putWatchState(client, snap) },
            onRequestSync = { client.sendMessage(WearWeatherProtocol.REQUEST_SYNC_PATH, ByteArray(0)) },
        )
        client.start()
        return client
    }

    fun publishWatchState(
        c: Context,
        s: WearWeatherSnapshot,
    ) {
        scope.launch {
            val client = get(c)
            client.awaitBound()
            putWatchState(client, s)
        }
    }

    suspend fun requestSync(c: Context): Boolean =
        get(c).sendMessage(WearWeatherProtocol.REQUEST_SYNC_PATH, ByteArray(0))

    private suspend fun putWatchState(
        client: WearLinkClientNode,
        s: WearWeatherSnapshot,
    ): Boolean =
        client.putData(
            WearWeatherProtocol.WATCH_STATE_PATH,
            WearWeatherProtocol.json
                .encodeToString(WearWatchState(s.generatedAtMillis, s.locations.size))
                .encodeToByteArray(),
        )
}

/**
 * True when the watch should ask the phone for a fresh weather snapshot upon
 * connecting: either no locations are cached locally, or the cached forecast
 * data is at least [staleThresholdMs] old.
 */
internal fun shouldRequestSync(
    snapshot: WearWeatherSnapshot,
    nowMillis: Long,
    staleThresholdMs: Long = WearLinkBridge.STALE_SNAPSHOT_MS,
): Boolean {
    if (snapshot.locations.isEmpty()) return true
    val dataTimestamp = snapshot.fetchedAtMillis.takeIf { it > 0L } ?: snapshot.generatedAtMillis
    if (dataTimestamp <= 0L) return true
    return (nowMillis - dataTimestamp) >= staleThresholdMs
}

/**
 * Observes [stateFlow] and, on each transition into [WearLinkState.Connected],
 * publishes the watch's current state and requests a sync when the local
 * snapshot is empty or stale. Pure coroutine helper so state transitions are
 * unit-tested directly without a conduit service.
 */
internal fun observeClientState(
    stateFlow: StateFlow<WearLinkState>,
    scope: CoroutineScope,
    currentSnapshot: () -> WearWeatherSnapshot,
    nowMillis: () -> Long = System::currentTimeMillis,
    onPublishWatchState: suspend (WearWeatherSnapshot) -> Unit,
    onRequestSync: suspend () -> Boolean,
): Job =
    scope.launch {
        var wasConnected = false
        stateFlow.collect { state ->
            val connected = state is WearLinkState.Connected
            if (connected && !wasConnected) {
                val snapshot = currentSnapshot()
                onPublishWatchState(snapshot)
                if (shouldRequestSync(snapshot, nowMillis())) {
                    onRequestSync()
                }
            }
            wasConnected = connected
        }
    }
