package com.vayunmathur.maps.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.maps.data.WearMapsStore
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.maps.WearPosition
import com.vayunmathur.library.wearlink.maps.WearRouteState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Maps: region/route/position
 * data items land in [WearMapsStore], watch state goes back as a data
 * item, and a fresh region is requested by message. Transport is
 * `WearLinkClientNode` (Messenger to the Watch app's conduit service);
 * this app owns no RFCOMM link. Delivery is bound to this process
 * being alive; the persisted store covers cold starts and link loss.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val store = WearMapsStore.get(context)
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                val text = body.decodeToString()
                when (path) {
                    WearMapsProtocol.REGION_PATH -> decode<WearMapSnapshot>(text)?.let(store::setSnapshot)
                    WearMapsProtocol.ROUTE_PATH -> decode<WearRouteState>(text)?.let(store::setRoute)
                    WearMapsProtocol.POSITION_PATH -> decode<WearPosition>(text)?.let(store::setPosition)
                }
            }
        }
        // Conduit appId = first path segment of the maps paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val created = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearMapsProtocol.REGION_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            created.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    val watchState = store.watchState()
                    runCatching {
                        created.putData(
                            WearMapsProtocol.WATCH_STATE_PATH,
                            WearMapsProtocol.json.encodeToString(watchState).encodeToByteArray(),
                        )
                    }
                    // Ask for a fresh region on (re)connect: not a user
                    // action, just the data path that feeds the map.
                    runCatching { created.sendMessage(WearMapsProtocol.REQUEST_REGION_PATH, ByteArray(0)) }
                }
                wasConnected = connected
            }
        }
        created.start()
        return created
    }

    private inline fun <reified T> decode(text: String): T? = runCatching {
        WearMapsProtocol.json.decodeFromString<T>(text)
    }.getOrElse {
        Log.status(TAG, "ignoring malformed data item")
        null
    }

    fun publishWatchState(context: Context) {
        val state = WearMapsStore.get(context).watchState()
        scope.launch {
            get(context).putData(
                WearMapsProtocol.WATCH_STATE_PATH,
                WearMapsProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }

    /** Ask the phone for a fresh region; false when no conduit session is live. */
    suspend fun requestRegion(context: Context): Boolean =
        get(context).sendMessage(WearMapsProtocol.REQUEST_REGION_PATH, ByteArray(0))
}
