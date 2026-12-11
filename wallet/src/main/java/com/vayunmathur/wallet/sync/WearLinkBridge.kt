package com.vayunmathur.wallet.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.library.wearlink.wallet.WalletWearSnapshot
import com.vayunmathur.wallet.data.WearWalletStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Watch side of the Watch conduit client for Wallet: snapshot data items
 * land in [WearWalletStore]; sync requests are messages. Transport is
 * `WearLinkClientNode` (Messenger to the Watch app's conduit service);
 * this app owns no RFCOMM link and holds no Bluetooth permission.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) { node ?: create(appContext).also { node = it } }
    }

    private fun create(context: Context): WearLinkClientNode {
        val listener =
            object : WearLinkListener {
                override fun onData(
                    path: String,
                    body: ByteArray,
                ) {
                    if (path != WalletWearProtocol.SNAPSHOT_PATH) return
                    val snapshot =
                        runCatching {
                            WalletWearProtocol.json.decodeFromString<WalletWearSnapshot>(body.decodeToString())
                        }.getOrNull()
                    if (snapshot == null) {
                        Log.status(TAG, "ignoring malformed snapshot")
                        return
                    }
                    WearWalletStore.get(context).setSnapshot(snapshot)
                }
            }
        val created = WearLinkClientNode(context, ConduitProtocol.routeKey(WalletWearProtocol.SNAPSHOT_PATH), listener)
        scope.launch {
            var wasConnected = false
            created.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected &&
                    !wasConnected &&
                    WearWalletStore
                        .get(context)
                        .passes.value
                        .isEmpty()
                ) {
                    runCatching {
                        requestSync(context)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.status(TAG, "failed requesting initial pass sync", e)
                    }
                }
                wasConnected = connected
            }
        }
        created.start()
        return created
    }

    /** Ask the phone for a fresh snapshot; false when no session is live. */
    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WalletWearProtocol.REQUEST_SYNC_PATH, ByteArray(0))
}
