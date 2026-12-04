package com.vayunmathur.launcher.sync

import android.content.Context
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.library.wearlink.launcher.WearFavoritesSnapshot
import com.vayunmathur.library.wearlink.launcher.WearLauncherProtocol
import com.vayunmathur.library.wearlink.launcher.WearLauncherWatchState
import com.vayunmathur.launcher.platform.InstalledApps
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Launcher: favorites data items
 * land in [WearLauncherStore], watch state goes back as a data item, and
 * request-sync is a message. Transport is `WearLinkClientNode` (Messenger
 * to the Watch app's conduit service); this app owns no RFCOMM link.
 * Delivery is bound to this process being alive; there is no
 * Play-services listener service.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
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
                WearLauncherStore.get(context).setSnapshot(snapshot, InstalledApps.load(context).size)
            }
        }
        // Conduit appId = first path segment of the launcher paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        return WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearLauncherProtocol.FAVORITES_PATH),
            listener,
        ).also { it.start() }
    }

    fun publishWatchState(context: Context, snapshot: WearFavoritesSnapshot, installedCount: Int) {
        val state = WearLauncherWatchState(
            appliedGeneratedAtMillis = snapshot.generatedAtMillis,
            favoriteCount = snapshot.favorites.size,
            installedCount = installedCount,
        )
        scope.launch {
            get(context).putData(
                WearLauncherProtocol.WATCH_STATE_PATH,
                WearLauncherProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }

    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearLauncherProtocol.REQUEST_SYNC_PATH, ByteArray(0))
}
