package com.vayunmathur.todo.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoPage
import com.vayunmathur.library.wearlink.todo.WearTodoPageRequest
import com.vayunmathur.library.wearlink.todo.WearTodoProtocol
import com.vayunmathur.library.wearlink.todo.WearTodoWatchState
import com.vayunmathur.todo.data.WearTodoStore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Todo: catalog/page data
 * items land in [WearTodoStore], watch state goes back as a data item,
 * pending ops and page/sync requests are messages. Transport is
 * `WearLinkClientNode` (Messenger to the Watch app's conduit service);
 * this app owns no RFCOMM link. Pending ops are (re)sent whenever the
 * conduit reports the link connected and whenever a new op is queued —
 * they leave the queue only when a phone page reflects them, never on
 * send alone. Delivery is bound to this process being alive; there is
 * no Play-services listener service.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.error(TAG, "wear bridge coroutine failed", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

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
                dispatchData(WearTodoStore.get(context), path, body)
            }
        }
        // Conduit appId = first path segment of the todo paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val created = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearTodoProtocol.CATALOG_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            created.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    flushPending(context)
                    requestSync(context)
                    publishWatchState(context)
                }
                wasConnected = connected
            }
        }
        created.start()
        return created
    }

    /** Dispatch an inbound conduit data item into [store]; internal for unit tests. */
    internal fun dispatchData(store: WearTodoStore, path: String, body: ByteArray) {
        when {
            path == WearTodoProtocol.CATALOG_PATH -> runCatching {
                WearTodoProtocol.json.decodeFromString<WearTodoCatalog>(body.decodeToString())
            }.onSuccess { store.setCatalog(it) }
                .onFailure { Log.error(TAG, "ignoring malformed catalog", it) }
            WearTodoProtocol.isPagePath(path) -> runCatching {
                WearTodoProtocol.json.decodeFromString<WearTodoPage>(body.decodeToString())
            }.onSuccess { store.setPage(it) }
                .onFailure { Log.error(TAG, "ignoring malformed page", it) }
        }
    }

    /** Sends every pending op; ops stay queued until a phone page reflects them. */
    fun flushPending(context: Context) {
        val ops = WearTodoStore.get(context).pendingOps.value
        if (ops.isEmpty()) return
        scope.launch {
            val link = get(context)
            for (op in ops) {
                link.sendMessage(
                    WearTodoProtocol.OP_PATH,
                    WearTodoProtocol.json.encodeToString(op).encodeToByteArray(),
                    requireAck = true,
                )
            }
        }
    }

    fun publishWatchState(context: Context) {
        val store = WearTodoStore.get(context)
        val state = WearTodoWatchState(
            appliedCatalogAtMillis = store.appliedCatalogAtMillis,
            cachedPages = store.pages.value.size,
            pendingOps = store.pendingOps.value.size,
        )
        scope.launch {
            get(context).putData(
                WearTodoProtocol.WATCH_STATE_PATH,
                WearTodoProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }

    /** Ask the phone for a fresh catalog + default pages; false when no session is live. */
    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearTodoProtocol.REQUEST_SYNC_PATH, ByteArray(0))

    /** Ask the phone for one page slice; the cached slice keeps rendering meanwhile. */
    suspend fun requestPage(context: Context, pageKey: String, offset: Int): Boolean =
        get(context).sendMessage(
            WearTodoProtocol.REQUEST_PAGE_PATH,
            WearTodoProtocol.json.encodeToString(WearTodoPageRequest(pageKey, offset))
                .encodeToByteArray(),
        )
}
