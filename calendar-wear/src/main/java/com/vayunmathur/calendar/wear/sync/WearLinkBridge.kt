package com.vayunmathur.calendar.wear.sync

import android.content.Context
import com.vayunmathur.calendar.wear.data.WearCalendarStore
import com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.wearlink.calendar.WearWatchState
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
 * Watch side of the Watch conduit client for Calendar: snapshot data items
 * land in [WearCalendarStore], watch state goes back as a data item, and
 * request-sync is a message. Transport is `WearLinkClientNode` (Messenger
 * to the Watch app's conduit service); this app owns no RFCOMM link.
 * Delivery is bound to this process being alive.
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
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                if (path != WearCalendarProtocol.SNAPSHOT_PATH) return
                val snapshot = runCatching {
                    WearCalendarProtocol.json.decodeFromString<WearCalendarSnapshot>(
                        body.decodeToString(),
                    )
                }.getOrNull()
                if (snapshot == null) {
                    Log.status(TAG, "ignoring malformed snapshot")
                    return
                }
                WearCalendarStore.get(context).setSnapshot(snapshot)
            }
        }
        // Conduit appId = first path segment of the calendar paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        return WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearCalendarProtocol.SNAPSHOT_PATH),
            listener,
        ).also { it.start() }
    }

    fun publishWatchState(context: Context, snapshot: WearCalendarSnapshot) {
        val state = WearWatchState(
            appliedGeneratedAtMillis = snapshot.generatedAtMillis,
            eventCount = snapshot.events.size,
        )
        scope.launch {
            get(context).putData(
                WearCalendarProtocol.WATCH_STATE_PATH,
                WearCalendarProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }

    /** Ask the phone for a fresh snapshot; false when no session is live. */
    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearCalendarProtocol.REQUEST_SYNC_PATH, ByteArray(0))
}
