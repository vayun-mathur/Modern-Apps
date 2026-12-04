package com.vayunmathur.contacts.sync

import android.content.Context
import com.vayunmathur.contacts.data.WearContactsStore
import com.vayunmathur.library.wearlink.contacts.WearContactsChunk
import com.vayunmathur.library.wearlink.contacts.WearContactsManifest
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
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
                runCatching {
                    when {
                        path == WearContactsProtocol.MANIFEST_PATH ->
                            watchStore.onManifest(decodeManifest(body))
                        WearContactsProtocol.chunkIndexFromPath(path) != null ->
                            watchStore.onChunk(decodeChunk(body))
                        else -> return
                    }
                }.onFailure { Log.status(TAG, "snapshot item ignored: ${it.message}") }
                val snapshot = watchStore.snapshot.value
                if (snapshot.manifest != null) {
                    scope.launch { WearWatchStatePublisher.publish(context, snapshot) }
                }
            }
        }
        // Conduit appId = first path segment of the contacts paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        return WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearContactsProtocol.MANIFEST_PATH),
            listener,
        ).also { it.start() }
    }

    /** Live-session check for capability probing (conduit link state, no node query). */
    fun isConnected(context: Context): Boolean = get(context).isConnected

    private fun decodeManifest(body: ByteArray): WearContactsManifest =
        WearContactsProtocol.json.decodeFromString(body.decodeToString())

    private fun decodeChunk(body: ByteArray): WearContactsChunk =
        WearContactsProtocol.json.decodeFromString(body.decodeToString())
}
