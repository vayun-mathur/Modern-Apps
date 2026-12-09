package com.vayunmathur.music.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.music.WearSearchRequest
import com.vayunmathur.library.wearlink.music.WearWatchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for Music: page snapshots +
 * playback state land in [WearMusicStore]; page/search requests and
 * playback ops are messages to the phone. Transport is
 * `WearLinkClientNode` (Messenger to the Watch app's conduit service);
 * this app owns no RFCOMM link and never owns playback — the UI binds
 * the phone-reported state in the store and sends ops. Delivery is
 * bound to this process being alive; pending ops are resent whenever
 * the conduit reports `Connected`.
 */
object WearLinkBridge {
    private const val TAG = "WearMusicBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null

    /** The process-wide conduit client node for the music companion, started on first use. */
    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) { node ?: create(appContext).also { node = it } }
    }

    private fun create(context: Context): WearLinkClientNode {
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                val text = body.decodeToString()
                when (path) {
                    WearMusicProtocol.PAGE_PATH -> runCatching {
                        WearMusicProtocol.json.decodeFromString<WearPageSnapshot>(text)
                    }.onSuccess { WearMusicStore.get(context).setPage(it) }
                        .onFailure { Log.status(TAG, "ignoring malformed page: ${it.message}") }
                    WearMusicProtocol.PLAYBACK_PATH -> runCatching {
                        WearMusicProtocol.json.decodeFromString<WearPlaybackState>(text)
                    }.onSuccess { WearMusicStore.get(context).setPlayback(it) }
                        .onFailure { Log.status(TAG, "ignoring malformed playback: ${it.message}") }
                }
            }
        }
        // Conduit appId = first path segment of the music paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val created = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearMusicProtocol.PAGE_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            created.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    flushPending(context)
                    WearMusicStore.get(context).publishWatchState()
                }
                wasConnected = connected
            }
        }
        created.start()
        return created
    }

    /** Ask the phone for one bounded page (first page when [WearPageRequest.cursor] is empty). */
    fun requestPage(context: Context, request: WearPageRequest) {
        scope.launch {
            get(context).sendMessage(
                WearMusicProtocol.PAGE_REQUEST_PATH,
                WearMusicProtocol.json.encodeToString(request).encodeToByteArray(),
            )
        }
    }

    /** Send a search query (typed or dictated) to the phone; results return as a SEARCH page. */
    fun requestSearch(context: Context, query: String, cursor: String = "") {
        scope.launch {
            get(context).sendMessage(
                WearMusicProtocol.SEARCH_REQUEST_PATH,
                WearMusicProtocol.json.encodeToString(WearSearchRequest(query, cursor)).encodeToByteArray(),
            )
        }
    }

    /** Send one op to the phone's playback service; the op also stays queued in the store until reflected. */
    fun sendOp(context: Context, op: WearMusicOp) {
        scope.launch {
            get(context).sendMessage(
                WearMusicProtocol.OP_PATH,
                WearMusicProtocol.json.encodeToString(op).encodeToByteArray(),
            )
        }
    }

    /** Resend every queued op on (re)connect; the phone executes, the watch only reflects state. */
    fun flushPending(context: Context) {
        for (op in WearMusicStore.get(context).pendingOps.value) sendOp(context, op)
    }

    /** Publish watch state as a data item. */
    fun publishWatchState(context: Context, state: WearWatchState) {
        scope.launch {
            get(context).putData(
                WearMusicProtocol.WATCH_STATE_PATH,
                WearMusicProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }
}
