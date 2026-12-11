package com.vayunmathur.launcher.sync

import android.content.Context
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.launcher.platform.InstalledApps
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.launcher.WearFavoritesSnapshot
import com.vayunmathur.library.wearlink.launcher.WearLauncherProtocol
import com.vayunmathur.library.wearlink.launcher.WearLauncherWatchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Launcher: favorites data items
 * land in [WearLauncherStore], watch state goes back as a data item, and
 * request-sync / open-on-phone are messages. Transport is `WearLinkClientNode`
 * (Messenger to the Watch app's conduit service); this app owns no RFCOMM link.
 * Delivery is bound to this process being alive; there is no
 * Play-services listener service.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    const val OPEN_ON_PHONE_PATH: String = "/launcher/open-on-phone"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                if (path != WearLauncherProtocol.FAVORITES_PATH) return
                val snapshot = runCatching {
                    WearLauncherProtocol.json.decodeFromString<WearFavoritesSnapshot>(body.decodeToString())
                }.getOrNull()
                if (snapshot == null) {
                    Log.status(TAG, "ignoring malformed favorites snapshot")
                    return
                }
                scope.launch {
                    WearLauncherStore.get(context).setSnapshot(snapshot, InstalledApps.load(context).size)
                }
            }
        }
        // Conduit appId = first path segment of the launcher paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val client = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearLauncherProtocol.FAVORITES_PATH),
            listener,
        )
        scope.launch {
            observeWearLinkConnections(
                states = client.state,
                loadSnapshot = {
                    val store = WearLauncherStore.get(context)
                    store.awaitLoaded()
                    store.snapshot.value
                },
                loadInstalledCount = { InstalledApps.load(context).size },
                onPublishWatchState = { snapshot, installedCount ->
                    publishWatchStateSuspend(client, snapshot, installedCount)
                },
                onRequestSync = {
                    client.sendMessage(WearLauncherProtocol.REQUEST_SYNC_PATH, ByteArray(0))
                },
            )
        }
        client.start()
        return client
    }

    fun publishWatchState(context: Context, snapshot: WearFavoritesSnapshot, installedCount: Int) {
        scope.launch {
            publishWatchStateSuspend(get(context), snapshot, installedCount)
        }
    }

    private suspend fun publishWatchStateSuspend(
        client: WearLinkClientNode,
        snapshot: WearFavoritesSnapshot,
        installedCount: Int,
    ) {
        val state = WearLauncherWatchState(
            appliedGeneratedAtMillis = snapshot.generatedAtMillis,
            favoriteCount = snapshot.favorites.size,
            installedCount = installedCount,
        )
        client.putData(
            WearLauncherProtocol.WATCH_STATE_PATH,
            WearLauncherProtocol.json.encodeToString(state).encodeToByteArray(),
        )
    }

    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearLauncherProtocol.REQUEST_SYNC_PATH, ByteArray(0))

    fun openOnPhone(context: Context) {
        scope.launch {
            get(context).sendMessage(OPEN_ON_PHONE_PATH, ByteArray(0))
        }
    }
}

/**
 * Watches conduit [states] and, on every transition into [WearLinkState.Connected],
 * publishes watch state with the real installed app count and triggers a sync request
 * when the watch has no favorites snapshot yet.
 */
internal suspend fun observeWearLinkConnections(
    states: Flow<WearLinkState>,
    loadSnapshot: suspend () -> WearFavoritesSnapshot,
    loadInstalledCount: suspend () -> Int,
    onPublishWatchState: suspend (WearFavoritesSnapshot, Int) -> Unit,
    onRequestSync: suspend () -> Unit,
) {
    var wasConnected = false
    states.collect { linkState ->
        val connected = linkState is WearLinkState.Connected
        if (connected && !wasConnected) {
            val snapshot = loadSnapshot()
            val installedCount = loadInstalledCount()
            onPublishWatchState(snapshot, installedCount)
            if (snapshot.favorites.isEmpty()) {
                onRequestSync()
            }
        }
        wasConnected = connected
    }
}
