package com.vayunmathur.library.wearlink.conduit

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.FileStreamSource
import com.vayunmathur.library.wearlink.SharedPrefsPeerAddressCache
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.StreamSink
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkNode
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.WearLinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * Android host behind each Watch app's thin `ConduitService`: owns the
 * single [WearLinkNode] (appId `watch_conduit`) plus a [ConduitRouter],
 * and speaks [ConduitProtocol] to local clients over Messenger. The host
 * is created with this device's fixed [WearLinkRole]: the watch listens
 * for the phone, the phone dials its paired watch.
 *
 * Trust: the service is bound under the signature permission, and on
 * register the host additionally verifies that the claimed caller
 * package is signed with this app's own certificate via
 * [PackageManager.checkSignatures] — a caller that cannot prove the
 * shared signing key is never registered. Sends from an unregistered
 * (or mismatched) Messenger are dropped.
 *
 * Streams cross the conduit buffered whole in a cache file (Stage A):
 * outbound chunks accumulate until close, then the peer transfer runs
 * through [WearLinkNode.sendStream] with its hash/size verification;
 * inbound chunks forward to the client as they arrive. No stream
 * resume across the local hop in this stage.
 */
class ConduitHost(
    private val context: Context,
    private val role: WearLinkRole,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val streamIds = AtomicLong(1)
    private val registrations = mutableMapOf<Messenger, String>()

    private val upstream: ConduitUpstream =
        object : ConduitUpstream {
            override fun sendMessage(
                path: String,
                body: ByteArray,
                requireAck: Boolean,
            ): Boolean {
                scope.launch { node.sendMessage(path, body, requireAck) }
                return node.isConnected
            }

            override fun putData(
                path: String,
                body: ByteArray,
            ): Boolean {
                scope.launch { node.putData(path, body) }
                return node.isConnected
            }

            override fun sendStream(
                path: String,
                header: StreamHeader,
                chunks: List<ByteArray>,
            ): Boolean {
                scope.launch {
                    val file = File(context.cacheDir, "conduit-stream-${streamIds.incrementAndGet()}.bin")
                    try {
                        file.outputStream().use { out -> chunks.forEach { out.write(it) } }
                        node.sendStream(path, FileStreamSource(file, header.sha256))
                    } finally {
                        file.delete()
                    }
                }
                return node.isConnected
            }
        }

    val router: ConduitRouter = ConduitRouter(upstream = upstream)

    /**
     * Persistent latest-wins mirror of the router's data cache, so a
     * snapshot that arrives while the receiving app is not running
     * survives this process and is replayed on its next registration —
     * on both hosts, in both directions.
     */
    private val dataStore = ConduitDataStore(File(context.filesDir, "conduit-data"))

    private val peerListener: WearLinkListener =
        object : WearLinkListener {
            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                // An open-on-phone request for an app with no live
                // registration can never be delivered by the router alone
                // (the app registers only while its sync is alive), so wake
                // it through its manifest receiver. A registered app gets
                // the message from the router and is not broadcast to.
                val openAppId =
                    if (OpenOnPhoneContract.isOpenRequest(path, body)) {
                        OpenOnPhoneContract.appIdForPath(path)
                    } else {
                        null
                    }
                val wasRegistered = openAppId != null && router.isRegistered(openAppId)
                router.onPeerMessage(path, body)
                if (openAppId != null && !wasRegistered) dispatchOpenOnPhone(openAppId, path, body)
            }

            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                router.onPeerData(path, body)
                dataStore.put(ConduitProtocol.routeKey(path), path, body)
            }

            override fun onStreamOpen(
                path: String,
                header: StreamHeader,
            ): StreamSink? {
                val streamId = streamIds.getAndIncrement()
                if (!router.onPeerStreamOpen(streamId, path, header)) return null
                return object : StreamSink {
                    override fun write(
                        bytes: ByteArray,
                        offset: Long,
                    ) {
                        router.onPeerStreamChunk(streamId, bytes)
                    }

                    override fun close(verified: Boolean) {
                        router.onPeerStreamClose(streamId, verified)
                    }
                }
            }
        }

    private val node: WearLinkNode = WearLinkNode(
        context,
        ConduitProtocol.CONDUIT_APP_ID,
        peerListener,
        role,
        peerCache = if (role == WearLinkRole.PHONE) SharedPrefsPeerAddressCache(context) else null,
    )

    /** The link state of the single peer node, for the hosting service/UI. */
    val nodeState get() = node.state

    private inner class ClientDownstream(
        private val appId: String,
        private val target: Messenger,
    ) : ConduitDownstream {
        override fun deliverMessage(
            path: String,
            body: ByteArray,
        ) = send(ConduitProtocol.MSG_ON_MESSAGE) {
            putString(ConduitProtocol.KEY_PATH, path)
            putByteArray(ConduitProtocol.KEY_BODY, body)
        }

        override fun deliverData(
            path: String,
            body: ByteArray,
        ) = send(ConduitProtocol.MSG_ON_DATA) {
            putString(ConduitProtocol.KEY_PATH, path)
            putByteArray(ConduitProtocol.KEY_BODY, body)
        }

        override fun deliverStatus(
            state: String,
            peerLabel: String?,
            reason: String?,
        ) = send(ConduitProtocol.MSG_ON_STATUS) {
            putString(ConduitProtocol.KEY_STATE, state)
            putString(ConduitProtocol.KEY_PEER_LABEL, peerLabel)
            putString(ConduitProtocol.KEY_REASON, reason)
        }

        override fun deliverStreamOpen(
            streamId: Long,
            path: String,
            header: StreamHeader,
        ): Boolean =
            send(ConduitProtocol.MSG_ON_STREAM_OPEN) {
                putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                putString(ConduitProtocol.KEY_PATH, path)
                putLong(ConduitProtocol.KEY_TOTAL_SIZE, header.totalSize)
                putString(ConduitProtocol.KEY_SHA256, header.sha256)
            }

        override fun deliverStreamChunk(
            streamId: Long,
            body: ByteArray,
        ) = send(ConduitProtocol.MSG_ON_STREAM_CHUNK) {
            putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
            putByteArray(ConduitProtocol.KEY_BODY, body)
        }

        override fun deliverStreamClose(
            streamId: Long,
            verified: Boolean,
        ) = send(ConduitProtocol.MSG_ON_STREAM_CLOSE) {
            putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
            putBoolean(ConduitProtocol.KEY_VERIFIED, verified)
        }

        private fun send(
            what: Int,
            fill: Bundle.() -> Unit,
        ): Boolean =
            try {
                val message = Message.obtain(null, what)
                message.data = Bundle().apply(fill)
                target.send(message)
                true
            } catch (_: RemoteException) {
                router.unregister(appId)
                false
            }
    }

    private val handler = Handler(Looper.getMainLooper()) { message -> handle(message) }
    val messenger = Messenger(handler)

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    fun start() {
        // Services call start on create, start-command and bind; only the
        // first call may restore state and launch the status collector.
        if (!started.compareAndSet(false, true)) return
        router.restoreCachedData(dataStore.load())
        node.start()
        scope.launch {
            node.state.collectLatest { state ->
                val (status, peer, reason) =
                    when (state) {
                        is WearLinkState.Connected ->
                            Triple(ConduitProtocol.STATUS_CONNECTED, state.peerLabel, null)
                        is WearLinkState.Connecting ->
                            Triple(ConduitProtocol.STATUS_CONNECTING, state.peerLabel, null)
                        is WearLinkState.Failed ->
                            Triple(ConduitProtocol.STATUS_FAILED, null, state.reason)
                        WearLinkState.PermissionMissing ->
                            Triple(ConduitProtocol.STATUS_PERMISSION_MISSING, null, null)
                        WearLinkState.BluetoothOff ->
                            Triple(ConduitProtocol.STATUS_BLUETOOTH_OFF, null, null)
                        WearLinkState.NoBondedPeer ->
                            Triple(ConduitProtocol.STATUS_NO_BONDED_PEER, null, null)
                        WearLinkState.NotInstalled ->
                            Triple(ConduitProtocol.STATUS_NOT_INSTALLED, null, null)
                        WearLinkState.Unavailable ->
                            Triple(ConduitProtocol.STATUS_UNAVAILABLE, null, null)
                        WearLinkState.Stopped ->
                            Triple(ConduitProtocol.STATUS_STOPPED, null, null)
                    }
                router.setLinkStatus(status, peer, reason)
                publishSnapshot(status, peer, reason)
            }
        }
    }

    fun stop() {
        node.stop()
    }

    /** Drop every registration bound to a dead binder (called on service unbind). */
    fun clearClients() {
        registrations.clear()
        for (appId in router.registeredApps()) router.unregister(appId)
        publishSnapshot()
    }

    private fun handle(message: Message): Boolean {
        val data = message.data ?: return true
        val replyTo = message.replyTo
        when (message.what) {
            ConduitProtocol.MSG_REGISTER -> handleRegister(replyTo, data)
            ConduitProtocol.MSG_UNREGISTER -> handleUnregister(replyTo)
            ConduitProtocol.MSG_SEND_MESSAGE -> handleSendMessage(replyTo, data)
            ConduitProtocol.MSG_PUT_DATA -> handlePutData(replyTo, data)
            ConduitProtocol.MSG_STREAM_OPEN -> handleStreamOpen(replyTo, data)
            ConduitProtocol.MSG_STREAM_CHUNK -> handleStreamChunk(replyTo, data)
            ConduitProtocol.MSG_STREAM_CLOSE -> handleStreamClose(replyTo, data)
        }
        return true
    }

    /**
     * Fire the open-on-phone broadcast at [appId]'s package (registered
     * package when known, else the merged-app package convention). The
     * target's manifest receiver launches its main activity; an absent app
     * is tolerated exactly like a sync trigger to an absent app.
     */
    private fun dispatchOpenOnPhone(
        appId: String,
        path: String,
        body: ByteArray,
    ) {
        if (appId.isEmpty()) return
        val targetPackage = OpenOnPhoneContract.targetPackage(appId, router.registeredPackages())
        val intent =
            Intent(OpenOnPhoneContract.ACTION).apply {
                setPackage(targetPackage)
                addFlags(OpenOnPhoneContract.broadcastFlags())
                putExtra(OpenOnPhoneContract.EXTRA_APP_ID, appId)
                putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, OpenOnPhoneContract.entityIdFor(path, body))
            }
        runCatching { context.sendBroadcast(intent, OpenOnPhoneContract.PERMISSION) }
            .onFailure { Log.status(TAG, "open-on-phone wake for $appId failed: ${it.message}") }
    }

    private fun handleRegister(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        if (replyTo == null) return
        val appId = data.getString(ConduitProtocol.KEY_APP_ID) ?: return
        val caller = data.getString(ConduitProtocol.KEY_CALLER_PACKAGE) ?: return
        if (!sameSignature(caller)) {
            Log.status(TAG, "refusing conduit register from unverified $caller")
            return
        }
        if (!ConduitProtocol.owns(appId, "/$appId/")) return
        registrations[replyTo] = appId
        router.register(appId, ClientDownstream(appId, replyTo), caller)
        publishSnapshot()
    }

    private fun handleUnregister(replyTo: Messenger?) {
        val appId = replyTo?.let { registrations.remove(it) } ?: return
        router.unregister(appId)
        publishSnapshot()
    }

    private fun handleSendMessage(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        router.onLocalMessage(
            appId,
            data.getString(ConduitProtocol.KEY_PATH) ?: return,
            data.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0),
            data.getBoolean(ConduitProtocol.KEY_REQUIRE_ACK),
        )
    }

    private fun handlePutData(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val body = data.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0)
        router.onLocalData(appId, path, body)
        dataStore.put(appId, path, body)
        publishSnapshot()
    }

    private fun handleStreamOpen(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        router.onLocalStreamOpen(
            appId,
            data.getLong(ConduitProtocol.KEY_STREAM_ID),
            data.getString(ConduitProtocol.KEY_PATH) ?: return,
            StreamHeader(
                data.getLong(ConduitProtocol.KEY_TOTAL_SIZE),
                data.getString(ConduitProtocol.KEY_SHA256) ?: "",
            ),
        )
    }

    private fun handleStreamChunk(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        if (registeredApp(replyTo, data) == null) return
        router.onLocalStreamChunk(
            data.getLong(ConduitProtocol.KEY_STREAM_ID),
            data.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0),
        )
    }

    private fun handleStreamClose(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        if (registeredApp(replyTo, data) == null) return
        router.onLocalStreamClose(data.getLong(ConduitProtocol.KEY_STREAM_ID))
    }

    /** The registered appId for this sender, only if the Bundle agrees with it. */
    private fun registeredApp(
        replyTo: Messenger?,
        data: Bundle,
    ): String? {
        val registered = replyTo?.let { registrations[it] } ?: return null
        val claimed = data.getString(ConduitProtocol.KEY_APP_ID)
        return if (claimed == null || claimed == registered) registered else null
    }

    private fun sameSignature(callerPackage: String): Boolean =
        runCatching {
            context.packageManager.checkSignatures(context.packageName, callerPackage) ==
                PackageManager.SIGNATURE_MATCH
        }.getOrDefault(false)

    private fun publishSnapshot(
        status: String? = null,
        peer: String? = null,
        reason: String? = null,
    ) {
        val (currentStatus, currentPeer, currentReason) = router.linkStatus()
        ConduitRuntime.update(
            ConduitSnapshot(
                linkState = status ?: currentStatus,
                peerLabel = peer ?: currentPeer,
                reason = reason ?: currentReason,
                registeredApps = router.registeredApps(),
                registeredPackages = router.registeredPackages(),
                counters = router.countersSnapshot(),
                cachedDataItems = router.cachedDataCount(),
            ),
        )
    }

    companion object {
        private const val TAG = "ConduitHost"

        /** SHA-256 hex helper kept for stream bookkeeping parity with the wire layer. */
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
