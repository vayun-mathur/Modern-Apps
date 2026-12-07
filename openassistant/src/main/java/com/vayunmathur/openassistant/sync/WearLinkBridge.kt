package com.vayunmathur.openassistant.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol
import com.vayunmathur.library.wearlink.openassistant.WearAssistantQuery
import com.vayunmathur.library.wearlink.openassistant.decodeWearAssistantAnswer
import com.vayunmathur.library.wearlink.openassistant.encodeWearAssistantQuery
import com.vayunmathur.openassistant.data.WearAssistantStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Watch side of the Watch conduit client for OpenAssistant: transcribed
 * queries go out as conduit messages and the phone's spoken-answer text
 * comes back into [WearAssistantStore]. Transport is `WearLinkClientNode`
 * (Messenger to the Watch app's conduit service); this app owns no
 * RFCOMM link and holds no Bluetooth permission for this channel. With
 * the Watch app absent the node reports `NotInstalled`/`Unavailable`
 * and the store keeps its honest phone-unreachable state. Delivery is
 * bound to this process being alive; nothing wakes a dead watch app.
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
        val store = WearAssistantStore.get()
        val listener =
            object : WearLinkListener {
                override fun onMessage(
                    path: String,
                    body: ByteArray,
                ) {
                    if (path != WearAssistantProtocol.ANSWER_PATH) return
                    val answer = decodeWearAssistantAnswer(body)
                    if (answer == null) {
                        Log.status(TAG, "ignoring malformed assistant answer")
                        return
                    }
                    store.applyAnswer(answer)
                }
            }
        // Conduit appId = first path segment of the assistant paths (the
        // ConduitProtocol route key), not an RFCOMM handshake capability.
        val created =
            WearLinkClientNode(
                context,
                ConduitProtocol.routeKey(WearAssistantProtocol.QUERY_PATH),
                listener,
            )
        scope.launch {
            created.state.collect { linkState -> store.setLinkState(linkState) }
        }
        created.start()
        return created
    }

    /**
     * Sends one transcribed query to the phone. False when no session is
     * live — the caller must surface phone-unreachable, never queue the
     * query as if it had been asked.
     */
    suspend fun sendQuery(
        context: Context,
        id: String,
        text: String,
    ): Boolean {
        val capped = text.take(WearAssistantProtocol.MAX_QUERY_CHARS)
        if (capped.isBlank()) return false
        WearAssistantStore.get().expectAnswer(id)
        return get(context).sendMessage(
            WearAssistantProtocol.QUERY_PATH,
            encodeWearAssistantQuery(WearAssistantQuery(id = id, text = capped)),
        )
    }
}
