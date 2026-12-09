package com.vayunmathur.contacts.sync

import android.content.Context
import com.vayunmathur.contacts.data.WearContactsStore
import com.vayunmathur.library.wearlink.contacts.WearContactsChunk
import com.vayunmathur.library.wearlink.contacts.WearContactsManifest
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Watch side of the Watch conduit client for Contacts: manifest/chunk
 * data items feed [WearContactsStore]'s reassembler, and a completed
 * snapshot publishes watch state back. Transport is `WearLinkClientNode`
 * (Messenger to the Watch app's conduit service); this app owns no
 * RFCOMM link. Delivery is bound to this process being alive; there is
 * no Play-services listener service.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null

    // One store shared with the UI so reassembly state is not split.
    @Volatile
    private var store: WearContactsStore? = null

    fun store(context: Context): WearContactsStore {
        val appContext = context.applicationContext
        return store ?: synchronized(this) {
            store ?: WearContactsStore(appContext).also { store = it }
        }
    }

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                val watchStore = store(context)
                val completed = runCatching {
                    when {
                        path == WearContactsProtocol.MANIFEST_PATH ->
                            watchStore.onManifest(decodeManifest(body))
                        WearContactsProtocol.chunkIndexFromPath(path) != null ->
                            watchStore.onChunk(decodeChunk(body))
                        else -> null
                    }
                }.onFailure {
                    Log.status(TAG, "snapshot item ignored: ${it.message}")
                }.getOrNull()
                if (completed != null) {
                    scope.launch { WearWatchStatePublisher.publish(context, completed) }
                }
            }
        }
        // Conduit appId = first path segment of the contacts paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val client = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearContactsProtocol.MANIFEST_PATH),
            listener,
        ).also { it.start() }
        // Ask the phone for a snapshot on every link Connected transition
        // while the local book is empty: push from the phone is not
        // one-shot (its Connected trigger fires on its own host's view of
        // the link), so the watch must not depend on a single create-time
        // request that can race the conduit bind and be lost. Mirrors the
        // watchfaces bridge's link-driven refresh.
        scope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected && store(context).snapshot.value.contacts.isEmpty()) {
                    WearWatchStatePublisher.requestSnapshot(context)
                }
                wasConnected = connected
            }
        }
        return client
    }

    /**
     * Dispatches a contact-delete request on the process-wide bridge scope so
     * navigating away from the detail screen never cancels the send, and
     * optimistically removes the contact from the local watch store once sent.
     */
    fun dispatchDelete(context: Context, contactId: Long) {
        val appContext = context.applicationContext
        scope.launch {
            if (WearWatchStatePublisher.requestDelete(appContext, contactId)) {
                store(appContext).removeContact(contactId)
            }
        }
    }

    /** Live-session check for capability probing (conduit link state, no node query). */
    fun isConnected(context: Context): Boolean = get(context).isConnected

    private fun decodeManifest(body: ByteArray): WearContactsManifest =
        WearContactsProtocol.json.decodeFromString(body.decodeToString())

    private fun decodeChunk(body: ByteArray): WearContactsChunk =
        WearContactsProtocol.json.decodeFromString(body.decodeToString())
}
