package com.vayunmathur.library.wearlink.conduit

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.StreamSink
import com.vayunmathur.library.wearlink.StreamSource
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkProtocol
import com.vayunmathur.library.wearlink.WearLinkState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Drop-in replacement for
 * [com.vayunmathur.library.wearlink.WearLinkNode] with the same used API
 * (constructor, [start]/[stop], [state], [sendMessage], [putData],
 * [sendStream] and the [WearLinkListener] callbacks), implemented over a
 * Messenger binding to the Watch app's conduit service instead of owning
 * an RFCOMM link. Only the Watch apps hold Bluetooth permissions; client
 * apps hold none for this channel.
 *
 * If the Watch app is absent the node reports [WearLinkState.NotInstalled];
 * if it is present but the service cannot be bound it reports
 * [WearLinkState.Unavailable]. Neither case crashes or blocks: sends
 * simply return false, exactly as an unconnected node does today.
 *
 * [request] is unsupported: it returns null. It is unused repo-wide (all
 * thirteen pairs use putData snapshots + sendMessage ops), so the conduit
 * protocol carries no request/response correlation; adding one later is
 * additive (a new message code), not a redesign.
 *
 * Ack semantics: with `requireAck = true`, [sendMessage] returns true once
 * the conduit has accepted the message for forwarding, not once the peer
 * app has processed it — the conduit has no per-message peer ack today.
 */
class WearLinkClientNode(
    context: Context,
    private val appId: String,
    private val listener: WearLinkListener,
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
    val state: StateFlow<WearLinkState> = _state.asStateFlow()
    val isConnected: Boolean get() = _state.value is WearLinkState.Connected

    private val streamIds = AtomicLong(1)
    private var thread: HandlerThread? = null
    private var incoming: Messenger? = null

    @Volatile private var conduit: Messenger? = null

    @Volatile private var bound = false
    private val inboundSinks = mutableMapOf<Long, Pair<StreamSink, Long>>()

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                val target = service?.let { Messenger(it) } ?: return
                conduit = target
                sendToConduit(ConduitProtocol.MSG_REGISTER) {
                    putString(ConduitProtocol.KEY_APP_ID, appId)
                    putString(ConduitProtocol.KEY_CALLER_PACKAGE, appContext.packageName)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                conduit = null
                if (bound) _state.value = WearLinkState.Unavailable
            }
        }

    fun start() {
        if (bound) return
        if (!isWatchInstalled()) {
            _state.value = WearLinkState.NotInstalled
            Log.status(TAG, "Watch app not installed; conduit unavailable for $appId")
            return
        }
        val worker = HandlerThread("WearLinkClient-$appId").also { it.start() }
        thread = worker
        incoming = Messenger(Handler(worker.looper) { msg -> handleConduitMessage(msg) })
        // Implicit bind by action + package, not an explicit component:
        // the phone and wear Watch apps declare different ConduitService
        // classes (com.vayunmathur.watch.service vs
        // com.vayunmathur.watch.wear.service) for the same CONDUIT action,
        // so an explicit phone class cannot resolve on a watch. The
        // <queries><package> entry in this library's manifest makes the
        // Watch package visible for the resolution, and the service's
        // signature permission still gates the bind.
        val intent =
            Intent(ConduitProtocol.ACTION).apply {
                setPackage(ConduitProtocol.WATCH_PACKAGE)
            }
        bound =
            runCatching { appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
                .getOrDefault(false)
        if (!bound) {
            _state.value = WearLinkState.Unavailable
            worker.quitSafely()
            thread = null
        }
    }

    fun stop() {
        if (bound) {
            sendToConduit(ConduitProtocol.MSG_UNREGISTER) {
                putString(ConduitProtocol.KEY_APP_ID, appId)
            }
            runCatching { appContext.unbindService(connection) }
        }
        bound = false
        conduit = null
        thread?.quitSafely()
        thread = null
        synchronized(inboundSinks) { inboundSinks.clear() }
        _state.value = WearLinkState.Stopped
    }

    suspend fun sendMessage(
        path: String,
        body: ByteArray,
        requireAck: Boolean = false,
    ): Boolean {
        if (body.size > WearLinkProtocol.MAX_MESSAGE_BYTES) return false
        return sendToConduit(ConduitProtocol.MSG_SEND_MESSAGE) {
            putString(ConduitProtocol.KEY_APP_ID, appId)
            putString(ConduitProtocol.KEY_PATH, path)
            putByteArray(ConduitProtocol.KEY_BODY, body)
            putBoolean(ConduitProtocol.KEY_REQUIRE_ACK, requireAck)
        }
    }

    /** Unsupported over the conduit (unused repo-wide); always returns null. See class KDoc. */
    @Suppress("FunctionOnlyReturningConstant")
    suspend fun request(
        path: String,
        body: ByteArray,
        timeoutMillis: Long = 10_000,
    ): ByteArray? {
        Log.status(TAG, "request $path (${body.size} bytes, ${timeoutMillis}ms) unsupported over conduit")
        return null
    }

    suspend fun putData(
        path: String,
        body: ByteArray,
    ): Boolean {
        if (body.size > WearLinkProtocol.MAX_DATA_ITEM_BYTES) return false
        return sendToConduit(ConduitProtocol.MSG_PUT_DATA) {
            putString(ConduitProtocol.KEY_APP_ID, appId)
            putString(ConduitProtocol.KEY_PATH, path)
            putByteArray(ConduitProtocol.KEY_BODY, body)
        }
    }

    suspend fun sendStream(
        path: String,
        source: StreamSource,
    ): Boolean {
        if (source.size > WearLinkProtocol.MAX_STREAM_BYTES) return false
        val streamId = streamIds.getAndIncrement()
        if (!sendToConduit(ConduitProtocol.MSG_STREAM_OPEN) {
                putString(ConduitProtocol.KEY_APP_ID, appId)
                putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                putString(ConduitProtocol.KEY_PATH, path)
                putLong(ConduitProtocol.KEY_TOTAL_SIZE, source.size)
                putString(ConduitProtocol.KEY_SHA256, source.sha256)
            }
        ) {
            return false
        }
        var offset = 0L
        while (offset < source.size) {
            val length =
                minOf(
                    WearLinkProtocol.STREAM_CHUNK_BYTES.toLong(),
                    source.size - offset,
                ).toInt()
            val chunk = source.readAt(offset, length)
            if (!sendToConduit(ConduitProtocol.MSG_STREAM_CHUNK) {
                    putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                    putByteArray(ConduitProtocol.KEY_BODY, chunk)
                }
            ) {
                return false
            }
            offset += chunk.size
        }
        return sendToConduit(ConduitProtocol.MSG_STREAM_CLOSE) {
            putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
        }
    }

    private fun isWatchInstalled(): Boolean =
        runCatching {
            appContext.packageManager.getPackageInfo(ConduitProtocol.WATCH_PACKAGE, 0)
            true
        }.getOrDefault(false)

    private fun sendToConduit(
        what: Int,
        fill: Bundle.() -> Unit,
    ): Boolean {
        val target = conduit ?: return false
        val reply = incoming ?: return false
        return try {
            val message = Message.obtain(null, what)
            message.replyTo = reply
            message.data = Bundle().apply(fill)
            target.send(message)
            true
        } catch (_: RemoteException) {
            false
        }
    }

    private fun handleConduitMessage(message: Message): Boolean {
        val data = message.data ?: return true
        when (message.what) {
            ConduitProtocol.MSG_ON_MESSAGE ->
                listener.onMessage(
                    data.getString(ConduitProtocol.KEY_PATH) ?: return true,
                    data.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0),
                )
            ConduitProtocol.MSG_ON_DATA ->
                listener.onData(
                    data.getString(ConduitProtocol.KEY_PATH) ?: return true,
                    data.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0),
                )
            ConduitProtocol.MSG_ON_STATUS ->
                _state.value =
                    mapStatus(
                        data.getString(ConduitProtocol.KEY_STATE),
                        data.getString(ConduitProtocol.KEY_PEER_LABEL),
                        data.getString(ConduitProtocol.KEY_REASON),
                    )
            ConduitProtocol.MSG_ON_STREAM_OPEN -> onStreamOpen(data)
            ConduitProtocol.MSG_ON_STREAM_CHUNK -> onStreamChunk(data)
            ConduitProtocol.MSG_ON_STREAM_CLOSE -> onStreamClose(data)
        }
        return true
    }

    private fun onStreamOpen(data: Bundle) {
        val streamId = data.getLong(ConduitProtocol.KEY_STREAM_ID)
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val header =
            StreamHeader(
                data.getLong(ConduitProtocol.KEY_TOTAL_SIZE),
                data.getString(ConduitProtocol.KEY_SHA256) ?: "",
            )
        val sink = listener.onStreamOpen(path, header) ?: return
        synchronized(inboundSinks) { inboundSinks[streamId] = sink to sink.resumeOffset }
    }

    private fun onStreamChunk(data: Bundle) {
        val streamId = data.getLong(ConduitProtocol.KEY_STREAM_ID)
        val bytes = data.getByteArray(ConduitProtocol.KEY_BODY) ?: return
        synchronized(inboundSinks) {
            val (sink, offset) = inboundSinks[streamId] ?: return
            runCatching { sink.write(bytes, offset) }
            inboundSinks[streamId] = sink to offset + bytes.size
        }
    }

    private fun onStreamClose(data: Bundle) {
        val streamId = data.getLong(ConduitProtocol.KEY_STREAM_ID)
        val verified = data.getBoolean(ConduitProtocol.KEY_VERIFIED)
        val sink = synchronized(inboundSinks) { inboundSinks.remove(streamId)?.first } ?: return
        runCatching { sink.close(verified) }
    }

    companion object {
        private const val TAG = "WearLinkClient"

        /** Map a conduit status string onto the shared link-state type. */
        fun mapStatus(
            state: String?,
            peerLabel: String?,
            reason: String?,
        ): WearLinkState =
            when (state) {
                ConduitProtocol.STATUS_CONNECTED -> WearLinkState.Connected(peerLabel ?: "")
                ConduitProtocol.STATUS_CONNECTING -> WearLinkState.Connecting(peerLabel ?: "")
                ConduitProtocol.STATUS_PERMISSION_MISSING -> WearLinkState.PermissionMissing
                ConduitProtocol.STATUS_BLUETOOTH_OFF -> WearLinkState.BluetoothOff
                ConduitProtocol.STATUS_NO_BONDED_PEER -> WearLinkState.NoBondedPeer
                ConduitProtocol.STATUS_NOT_INSTALLED -> WearLinkState.NotInstalled
                ConduitProtocol.STATUS_UNAVAILABLE -> WearLinkState.Unavailable
                ConduitProtocol.STATUS_STOPPED -> WearLinkState.Stopped
                else -> WearLinkState.Failed(reason ?: state ?: "unknown conduit status")
            }
    }
}
