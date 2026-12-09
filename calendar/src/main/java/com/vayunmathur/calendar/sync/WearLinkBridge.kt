package com.vayunmathur.calendar.sync

import android.content.Context
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.calendar.WearCalendarOp
import com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.wearlink.calendar.WearWatchState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Calendar: snapshot data items
 * land in [WearCalendarStore], watch state goes back as a data item, and
 * request-sync / delete / open-on-phone are messages. Transport is
 * `WearLinkClientNode` (Messenger to the Watch app's conduit service); this
 * app owns no RFCOMM link.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"

    /** Conduit path for the watch "Open on phone" handoff. */
    const val OPEN_ON_PHONE_PATH: String = "/calendar/open-on-phone"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    /** True when the watch conduit currently reports a live link to the phone. */
    fun isConnected(context: Context): Boolean = get(context).isConnected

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
        val client = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearCalendarProtocol.SNAPSHOT_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    val snapshot = WearCalendarStore.get(context).snapshot.value
                    publishWatchState(context, snapshot)
                    if (snapshot.generatedAtMillis == 0L) {
                        requestSync(context)
                    }
                }
                wasConnected = connected
            }
        }
        client.start()
        return client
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

    /**
     * Send a delete op to the phone on the process-wide bridge scope (so leaving
     * the detail screen cannot cancel it) and optimistically remove the occurrence
     * from [WearCalendarStore] when the conduit accepts the message.
     */
    fun requestDeleteAsync(
        context: Context,
        eventId: Long,
        startMillis: Long,
    ): Deferred<Boolean> {
        val appContext = context.applicationContext
        return scope.async {
            deleteEvent(appContext, eventId, startMillis)
        }
    }

    /** Suspend delete helper; returns true only when connected and accepted by the conduit. */
    suspend fun deleteEvent(
        context: Context,
        eventId: Long,
        startMillis: Long,
    ): Boolean {
        val appContext = context.applicationContext
        val client = get(appContext)
        if (!client.isConnected) return false
        val body =
            WearCalendarProtocol.json
                .encodeToString(
                    WearCalendarOp(
                        kind = WearCalendarOp.OP_DELETE_EVENT,
                        eventId = eventId,
                        startMillis = startMillis,
                    ),
                ).encodeToByteArray()
        val sent = client.sendMessage(WearCalendarProtocol.OP_PATH, body)
        if (sent) {
            WearCalendarStore.get(appContext).removeOccurrence(eventId, startMillis)
        }
        return sent
    }

    /** Send the open-on-phone handoff carrying [entityId] on the process-wide scope. */
    fun openOnPhone(
        context: Context,
        entityId: String,
    ) {
        val appContext = context.applicationContext
        scope.launch {
            get(appContext).sendMessage(
                OPEN_ON_PHONE_PATH,
                entityId.encodeToByteArray(),
            )
        }
    }
}
