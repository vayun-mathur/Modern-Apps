package com.vayunmathur.library.wearlink.conduit

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BadParcelableException
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SharedMemory
import android.os.TransactionTooLargeException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.FileStreamSource
import com.vayunmathur.library.wearlink.SharedPrefsPeerAddressCache
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.StreamSink
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkNode
import com.vayunmathur.library.wearlink.WearLinkProtocol
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Serialized FIFO outbound queue from [ConduitHost] onto [WearLinkNode].
 * Preserves arrival order across messages, data items, and streams while
 * coalescing rapid camera preview frames so slow Bluetooth links do not build
 * an unbounded frame backlog. Pure Kotlin (unit-tested directly).
 */
internal class ConduitOutboundQueue(
    private val sendMessage: suspend (path: String, body: ByteArray, requireAck: Boolean) -> Boolean,
    private val putData: suspend (path: String, body: ByteArray) -> Boolean,
    private val sendStreamFile: suspend (path: String, header: StreamHeader, file: File) -> Boolean,
) {
    private sealed interface Op {
        data class Message(
            val path: String,
            val body: ByteArray,
            val requireAck: Boolean,
        ) : Op

        data class Data(
            val path: String,
            val body: ByteArray,
        ) : Op

        data class StreamFile(
            val path: String,
            val header: StreamHeader,
            val file: File,
        ) : Op
    }

    private val lock = Any()
    private val queue = ArrayDeque<Op>()
    private var signal = Channel<Unit>(Channel.CONFLATED)
    private var active = false
    private var workerJob: Job? = null

    fun start(scope: CoroutineScope) {
        synchronized(lock) {
            if (active && workerJob?.isActive == true) return
            active = true
            val ch = Channel<Unit>(Channel.CONFLATED)
            signal = ch
            workerJob = scope.launch { drainLoop(ch) }
            if (queue.isNotEmpty()) ch.trySend(Unit)
        }
    }

    fun stop() {
        val pending: List<Op>
        synchronized(lock) {
            active = false
            workerJob?.cancel()
            workerJob = null
            signal.close()
            pending = queue.toList()
            queue.clear()
        }
        for (op in pending) {
            if (op is Op.StreamFile) runCatching { op.file.delete() }
        }
    }

    fun enqueueMessage(
        path: String,
        body: ByteArray,
        requireAck: Boolean,
    ): Boolean = enqueue(Op.Message(path, body, requireAck))

    fun enqueueData(
        path: String,
        body: ByteArray,
    ): Boolean = enqueue(Op.Data(path, body))

    fun enqueueStreamFile(
        path: String,
        header: StreamHeader,
        file: File,
    ): Boolean = enqueue(Op.StreamFile(path, header, file))

    private fun enqueue(op: Op): Boolean {
        val ch: Channel<Unit>
        synchronized(lock) {
            if (!active) {
                if (op is Op.StreamFile) runCatching { op.file.delete() }
                return false
            }
            if (op is Op.Message && op.path == WearCameraProtocol.PREVIEW_FRAME_PATH) {
                queue.removeAll { it is Op.Message && it.path == WearCameraProtocol.PREVIEW_FRAME_PATH }
            }
            queue.addLast(op)
            ch = signal
        }
        ch.trySend(Unit)
        return true
    }

    private suspend fun drainLoop(ch: Channel<Unit>) {
        for (tick in ch) {
            while (true) {
                val op = synchronized(lock) { queue.removeFirstOrNull() } ?: break
                when (op) {
                    is Op.Message ->
                        try {
                            sendMessage(op.path, op.body, op.requireAck)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            runCatching {
                                Log.debug("ConduitOutboundQueue", "sendMessage failed for ${op.path}", expected)
                            }
                        }
                    is Op.Data ->
                        try {
                            putData(op.path, op.body)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            runCatching {
                                Log.debug("ConduitOutboundQueue", "putData failed for ${op.path}", expected)
                            }
                        }
                    is Op.StreamFile -> {
                        try {
                            sendStreamFile(op.path, op.header, op.file)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            runCatching {
                                Log.debug("ConduitOutboundQueue", "sendStreamFile failed for ${op.path}", expected)
                            }
                        } finally {
                            runCatching { op.file.delete() }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Android host behind each Watch app's thin `ConduitService`: owns the
 * single [WearLinkNode] (appId `watch_conduit`) plus a [ConduitRouter],
 * and speaks [ConduitProtocol] to local clients over Messenger on a
 * dedicated background [HandlerThread].
 *
 * Trust: the service is bound under the signature permission, and on
 * register the host verifies both the claimed caller package's signature
 * and (when `sendingUid > 0`) that the kernel-authenticated UID shares
 * this app's signing certificate and owns the claimed package. Every
 * registered client binder is linked via [IBinder.linkToDeath] so dead
 * clients are cleaned up promptly and open-on-phone wakes fall back to
 * the manifest broadcast whenever live delivery fails.
 */
class ConduitHost(
    private val context: Context,
    private val role: WearLinkRole,
    private val onOpenOnPhoneFallback: OpenOnPhoneFallback? = null,
) {
    private class ClientRegistration(
        val appId: String,
        val binder: IBinder,
        val downstream: ClientDownstream,
        val deathRecipient: IBinder.DeathRecipient,
    )

    private val lifecycleLock = Any()
    private val registrationsLock = Any()
    private val dataPersistLock = Any()
    private val activeStreamFds = mutableSetOf<ParcelFileDescriptor>()
    private var scope: CoroutineScope = newScope()
    private var stateJob: Job? = null
    private val restored = AtomicBoolean(false)

    @Volatile private var running = false

    private val streamIds = AtomicLong(1)
    private val registrations = mutableMapOf<IBinder, ClientRegistration>()

    private val pendingOutboundData = PendingOutboundDataCache()

    private val outboundQueue =
        ConduitOutboundQueue(
            sendMessage = { path, body, requireAck -> node.sendMessage(path, body, requireAck) },
            putData = { path, body ->
                val ok = node.putData(path, body)
                if (ok) pendingOutboundData.recordSuccess(path, body) else pendingOutboundData.recordFailure(path, body)
                ok
            },
            sendStreamFile = { path, header, file ->
                node.sendStream(path, FileStreamSource(file, header.sha256))
            },
        )

    private val upstream: ConduitUpstream =
        object : ConduitUpstream {
            override fun sendMessage(
                path: String,
                body: ByteArray,
                requireAck: Boolean,
            ): Boolean = outboundQueue.enqueueMessage(path, body, requireAck) && node.isConnected

            override fun putData(
                path: String,
                body: ByteArray,
            ): Boolean = outboundQueue.enqueueData(path, body)

            override fun sendStream(
                path: String,
                header: StreamHeader,
                chunks: List<ByteArray>,
            ): Boolean {
                val file =
                    try {
                        File.createTempFile("conduit-stream-", ".bin", context.cacheDir).also { tmp ->
                            tmp.outputStream().use { out -> chunks.forEach { out.write(it) } }
                        }
                    } catch (e: IOException) {
                        Log.status(TAG, "stream temp write failed for $path: ${e.message}")
                        return false
                    }
                return sendStreamFile(path, header, file)
            }

            override fun sendStreamFile(
                path: String,
                header: StreamHeader,
                file: File,
            ): Boolean = outboundQueue.enqueueStreamFile(path, header, file)
        }

    val router: ConduitRouter =
        ConduitRouter(
            upstream = upstream,
            streamSpoolDir = context.cacheDir,
        )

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
                val appId = ConduitProtocol.routeKey(path)
                if (OpenOnPhoneContract.shouldLaunchFromHost(role, path, body)) {
                    dispatchOpenOnPhoneFromHost(OpenOnPhoneContract.appIdForPath(path), path, body)
                    publishSnapshot()
                    return
                }
                val openAppId =
                    if (OpenOnPhoneContract.isOpenRequest(path, body)) {
                        OpenOnPhoneContract.appIdForPath(path)
                    } else {
                        null
                    }
                val delivered = router.onPeerMessage(path, body)
                if (openAppId != null && !delivered) dispatchOpenOnPhone(openAppId, path, body)
                if (ConduitWakeContract.isUrgentWakeMessage(path, body)) {
                    dispatchWakeMessage(appId, path, body)
                } else if (role == WearLinkRole.PHONE && ConduitWakeContract.isSyncRequestMessage(path)) {
                    dispatchSyncRequestWake(appId)
                }
                publishSnapshot()
            }

            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                val appId = ConduitProtocol.routeKey(path)
                synchronized(dataPersistLock) {
                    router.onPeerData(path, body)
                    if (appId.isNotEmpty()) {
                        dataStore.put(appId, path, body)
                    }
                }
                publishSnapshot()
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
                        if (!router.onPeerStreamChunk(streamId, bytes)) {
                            throw IOException("downstream stream delivery failed for $path")
                        }
                    }

                    override fun close(verified: Boolean) {
                        router.onPeerStreamClose(streamId, verified)
                    }
                }
            }
        }

    private val node: WearLinkNode =
        WearLinkNode(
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
        ) = send(ConduitProtocol.MSG_ON_MESSAGE, largeBody = body) {
            putString(ConduitProtocol.KEY_PATH, path)
        }

        override fun deliverData(
            path: String,
            body: ByteArray,
        ) = send(ConduitProtocol.MSG_ON_DATA, largeBody = body) {
            putString(ConduitProtocol.KEY_PATH, path)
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
        ) = send(ConduitProtocol.MSG_ON_STREAM_CHUNK, largeBody = body) {
            putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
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
            largeBody: ByteArray? = null,
            fill: Bundle.() -> Unit,
        ): Boolean {
            val crossProcess = !ConduitIpc.isLocalBinder(target)
            for (attempt in 0 until MAX_IPC_RETRIES) {
                var shmem: SharedMemory? = null
                try {
                    val message = Message.obtain(null, what)
                    val bundle = Bundle().apply(fill)
                    if (largeBody != null) {
                        shmem = ConduitIpc.writePayload(bundle, largeBody, crossProcess)
                    }
                    message.data = bundle
                    target.send(message)
                    return true
                } catch (_: DeadObjectException) {
                    onClientDied(target.binder, appId, this)
                    return false
                } catch (e: TransactionTooLargeException) {
                    Log.status(
                        TAG,
                        "binder buffer full sending what=$what to $appId " +
                            "(attempt ${attempt + 1}/$MAX_IPC_RETRIES): ${e.message}",
                    )
                    if (attempt + 1 < MAX_IPC_RETRIES) {
                        try {
                            Thread.sleep(IPC_RETRY_BASE_MS * (attempt + 1))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return false
                        }
                    }
                } catch (e: RemoteException) {
                    Log.status(TAG, "conduit send what=$what to $appId failed: ${e.message}")
                    return false
                } finally {
                    if (crossProcess) {
                        runCatching { shmem?.close() }
                    }
                }
            }
            return false
        }
    }

    private var handlerThread = newHandlerThread()
    private var handlerThreadQuit = false
    private var handler = Handler(handlerThread.looper) { message -> handle(message) }
    private var _messenger = Messenger(handler)
    val messenger: Messenger
        get() = synchronized(lifecycleLock) { _messenger }

    private fun newHandlerThread(): HandlerThread =
        HandlerThread("ConduitHost-${role.name}").apply { start() }

    fun start() {
        synchronized(lifecycleLock) {
            if (handlerThreadQuit || !handlerThread.isAlive) {
                val freshThread = newHandlerThread()
                val freshHandler = Handler(freshThread.looper) { message -> handle(message) }
                handlerThread = freshThread
                handlerThreadQuit = false
                handler = freshHandler
                _messenger = Messenger(freshHandler)
            }
            if (!scope.isActive) {
                scope = newScope()
            }
            if (restored.compareAndSet(false, true)) {
                val restoreTask = {
                    synchronized(dataPersistLock) {
                        router.restoreCachedData(dataStore.load())
                    }
                    publishSnapshot()
                }
                if (handlerThread.isAlive) {
                    handler.post(restoreTask)
                } else {
                    scope.launch { restoreTask() }
                }
            }
            if (!running) {
                running = true
                outboundQueue.start(scope)
                stateJob =
                    scope.launch {
                        node.state.collectLatest { state ->
                            val (status, peer, reason) = mapNodeState(state)
                            router.setLinkStatus(status, peer, reason)
                            if (state is WearLinkState.Connected) {
                                for ((path, body) in pendingOutboundData.snapshot()) {
                                    outboundQueue.enqueueData(path, body)
                                }
                            }
                            publishSnapshot(status, peer, reason)
                        }
                    }
            }
        }
        // Always re-invoke node.start(): it is idempotent while running and
        // recovers cleanly after PermissionMissing or BluetoothOff.
        node.start()
    }

    fun stop() {
        val threadToQuit: HandlerThread?
        val fdsToClose: List<ParcelFileDescriptor>
        synchronized(lifecycleLock) {
            running = false
            stateJob?.cancel()
            stateJob = null
            outboundQueue.stop()
            scope.cancel()
            scope = newScope()
            threadToQuit = if (!handlerThreadQuit) handlerThread else null
            handlerThreadQuit = true
            fdsToClose = activeStreamFds.toList()
            activeStreamFds.clear()
        }
        fdsToClose.forEach { runCatching { it.close() } }
        node.stop()
        clearClients()
        threadToQuit?.quitSafely()
    }

    /** Drop every registration bound to a dead binder (called on service unbind). */
    fun clearClients() {
        val snapshot =
            synchronized(registrationsLock) {
                registrations.values.toList().also { registrations.clear() }
            }
        for (reg in snapshot) {
            runCatching { reg.binder.unlinkToDeath(reg.deathRecipient, 0) }
            router.unregister(reg.appId, reg.downstream)
        }
        for (appId in router.registeredApps()) router.unregister(appId)
        publishSnapshot()
    }

    private fun handle(message: Message): Boolean {
        val data =
            try {
                message.data
            } catch (expected: BadParcelableException) {
                Log.status(TAG, "Ignoring malformed IPC bundle for what=${message.what}: ${expected.message}")
                return true
            } ?: return true
        val replyTo = message.replyTo
        try {
            when (message.what) {
                ConduitProtocol.MSG_REGISTER -> handleRegister(replyTo, data, message.sendingUid)
                ConduitProtocol.MSG_UNREGISTER -> handleUnregister(replyTo)
                ConduitProtocol.MSG_SEND_MESSAGE -> handleSendMessage(replyTo, data)
                ConduitProtocol.MSG_PUT_DATA -> handlePutData(replyTo, data)
                ConduitProtocol.MSG_STREAM_OPEN -> handleStreamOpen(replyTo, data)
                ConduitProtocol.MSG_STREAM_CHUNK -> handleStreamChunk(replyTo, data)
                ConduitProtocol.MSG_STREAM_CLOSE -> handleStreamClose(replyTo, data)
            }
        } catch (expected: BadParcelableException) {
            Log.status(TAG, "Ignoring unreadable IPC extras for what=${message.what}: ${expected.message}")
        }
        return true
    }

    /**
     * Fire the open-on-phone broadcast at [appId]'s package (registered
     * package when known, else the merged-app package convention). The
     * target's manifest receiver launches its main activity; an absent app
     * is tolerated exactly like a sync trigger to an absent app.
     */
    private fun dispatchOpenOnPhoneFromHost(
        appId: String,
        path: String,
        body: ByteArray,
    ) {
        if (appId.isEmpty()) return
        val targetPackage = OpenOnPhoneContract.targetPackage(appId, router.registeredPackages())
        val entityId = OpenOnPhoneContract.entityIdFor(path, body)
        val result = OpenOnPhoneLauncher.launchFromHost(context, targetPackage, entityId, onOpenOnPhoneFallback)
        if (result == OpenOnPhoneLauncher.HostLaunchResult.RESTRICTED && !router.onPeerMessage(path, body)) {
            dispatchOpenOnPhone(appId, path, body)
        }
    }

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

    private fun dispatchWakeMessage(
        appId: String,
        path: String,
        body: ByteArray,
    ) {
        if (appId.isEmpty()) return
        val targetPackage = ConduitWakeContract.targetPackage(appId, router.registeredPackages())
        val intent =
            Intent(ConduitWakeContract.ACTION).apply {
                setPackage(targetPackage)
                addFlags(ConduitWakeContract.broadcastFlags())
                putExtra(ConduitWakeContract.EXTRA_APP_ID, appId)
                putExtra(ConduitWakeContract.EXTRA_PATH, path)
                putExtra(ConduitWakeContract.EXTRA_BODY, body)
            }
        runCatching { context.sendBroadcast(intent, ConduitWakeContract.PERMISSION) }
            .onFailure { Log.status(TAG, "urgent wake for $appId ($path) failed: ${it.message}") }
    }

    private fun dispatchSyncRequestWake(appId: String) {
        if (appId.isEmpty()) return
        val targetPackage = ConduitWakeContract.targetPackage(appId, router.registeredPackages())
        if (targetPackage == ConduitSync.SENDER_PACKAGE) return
        val intent =
            Intent(ConduitSync.ACTION).apply {
                setPackage(targetPackage)
                addFlags(ConduitWakeContract.broadcastFlags())
                putExtra(ConduitSync.EXTRA_APP_ID, appId)
            }
        runCatching { context.sendBroadcast(intent, ConduitSync.PERMISSION) }
            .onFailure { Log.status(TAG, "sync-request wake for $appId failed: ${it.message}") }
    }

    private fun handleRegister(
        replyTo: Messenger?,
        data: Bundle,
        sendingUid: Int,
    ) {
        if (replyTo == null) return
        val appId = data.getString(ConduitProtocol.KEY_APP_ID) ?: return
        val caller = data.getString(ConduitProtocol.KEY_CALLER_PACKAGE) ?: return
        if (!verifyCaller(caller, sendingUid)) {
            Log.status(TAG, "refusing conduit register from unverified $caller (uid=$sendingUid)")
            return
        }
        if (!ConduitProtocol.owns(appId, "/$appId/")) return
        val binder = replyTo.binder
        val downstream = ClientDownstream(appId, replyTo)
        val deathRecipient = IBinder.DeathRecipient { onClientDied(binder, appId, downstream) }
        try {
            binder.linkToDeath(deathRecipient, 0)
        } catch (_: RemoteException) {
            return
        }
        val stale = mutableListOf<ClientRegistration>()
        synchronized(registrationsLock) {
            registrations.remove(binder)?.let { stale.add(it) }
            val iter = registrations.entries.iterator()
            while (iter.hasNext()) {
                val existing = iter.next().value
                if (existing.appId == appId) {
                    stale.add(existing)
                    iter.remove()
                }
            }
            registrations[binder] = ClientRegistration(appId, binder, downstream, deathRecipient)
        }
        for (old in stale) {
            runCatching { old.binder.unlinkToDeath(old.deathRecipient, 0) }
            if (old.appId != appId) {
                router.unregister(old.appId, old.downstream)
            }
        }
        val stillCurrentBefore =
            synchronized(registrationsLock) {
                registrations[binder]?.downstream === downstream
            }
        if (!stillCurrentBefore) {
            publishSnapshot()
            return
        }
        router.register(appId, downstream, caller)
        val stillCurrentAfter =
            synchronized(registrationsLock) {
                registrations[binder]?.downstream === downstream
            }
        if (!stillCurrentAfter) {
            router.unregister(appId, downstream)
        }
        publishSnapshot()
    }

    private fun handleUnregister(replyTo: Messenger?) {
        val binder = replyTo?.binder ?: return
        val reg = synchronized(registrationsLock) { registrations.remove(binder) } ?: return
        runCatching { reg.binder.unlinkToDeath(reg.deathRecipient, 0) }
        router.unregister(reg.appId, reg.downstream)
        publishSnapshot()
    }

    private fun onClientDied(
        binder: IBinder,
        appId: String,
        downstream: ClientDownstream,
    ) {
        val removed =
            synchronized(registrationsLock) {
                val current = registrations[binder]
                if (current != null && current.downstream === downstream) {
                    registrations.remove(binder)
                } else {
                    null
                }
            }
        if (removed != null) {
            runCatching { removed.binder.unlinkToDeath(removed.deathRecipient, 0) }
        }
        router.unregister(appId, downstream)
        publishSnapshot()
    }

    private fun handleSendMessage(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val body = ConduitIpc.readPayload(data, WearLinkProtocol.MAX_MESSAGE_BYTES) ?: return
        router.onLocalMessage(
            appId,
            path,
            body,
            data.getBoolean(ConduitProtocol.KEY_REQUIRE_ACK),
        )
    }

    private fun handlePutData(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val body = ConduitIpc.readPayload(data, WearLinkProtocol.MAX_DATA_ITEM_BYTES) ?: return
        val accepted =
            synchronized(dataPersistLock) {
                if (!router.onLocalData(appId, path, body)) {
                    false
                } else {
                    dataStore.put(appId, path, body)
                    true
                }
            }
        if (!accepted) return
        publishSnapshot()
    }

    private fun handleStreamOpen(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val pfd = ConduitIpc.getBodyFd(data)
        val appId = registeredApp(replyTo, data)
        val path = data.getString(ConduitProtocol.KEY_PATH)
        val totalSize = data.getLong(ConduitProtocol.KEY_TOTAL_SIZE)
        val sha256 = data.getString(ConduitProtocol.KEY_SHA256) ?: ""
        if (pfd != null) {
            if (
                appId == null ||
                path == null ||
                !ConduitProtocol.owns(appId, path) ||
                totalSize < 0L ||
                totalSize > WearLinkProtocol.MAX_STREAM_BYTES
            ) {
                runCatching { pfd.close() }
                return
            }
            val header = StreamHeader(totalSize, sha256)
            val currentScope =
                synchronized(lifecycleLock) {
                    if (!running) {
                        null
                    } else {
                        activeStreamFds.add(pfd)
                        scope
                    }
                }
            if (currentScope == null) {
                runCatching { pfd.close() }
                return
            }
            val started = AtomicBoolean(false)
            val job =
                currentScope.launch(Dispatchers.IO) {
                    started.set(true)
                    try {
                        receiveStreamFromFd(appId, path, header, pfd)
                    } finally {
                        synchronized(lifecycleLock) { activeStreamFds.remove(pfd) }
                    }
                }
            job.invokeOnCompletion {
                if (!started.get()) {
                    synchronized(lifecycleLock) { activeStreamFds.remove(pfd) }
                    runCatching { pfd.close() }
                }
            }
            return
        }
        if (appId == null || path == null) return
        router.onLocalStreamOpen(
            appId,
            data.getLong(ConduitProtocol.KEY_STREAM_ID),
            path,
            StreamHeader(totalSize, sha256),
        )
    }

    private fun receiveStreamFromFd(
        appId: String,
        path: String,
        header: StreamHeader,
        pfd: ParcelFileDescriptor,
    ) {
        val file =
            try {
                File.createTempFile("conduit-stream-", ".bin", context.cacheDir)
            } catch (e: IOException) {
                runCatching { pfd.close() }
                Log.status(TAG, "stream temp create failed for $path: ${e.message}")
                return
            }
        var handedOff = false
        try {
            var bytesRead = 0L
            val ok =
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                        BufferedOutputStream(FileOutputStream(file)).use { out ->
                            val buf = ByteArray(ConduitIpc.STREAM_PIPE_CHUNK_BYTES)
                            while (running) {
                                val n = input.read(buf)
                                if (n < 0) break
                                bytesRead += n
                                if (bytesRead > WearLinkProtocol.MAX_STREAM_BYTES || bytesRead > header.totalSize) {
                                    throw IOException("stream exceeded declared size ${header.totalSize}")
                                }
                                out.write(buf, 0, n)
                            }
                            out.flush()
                        }
                    }
                    running && bytesRead == header.totalSize
                } catch (e: IOException) {
                    Log.status(TAG, "stream pipe read failed for $path: ${e.message}")
                    false
                }
            if (!ok) return
            handedOff = true
            router.onLocalStreamFile(appId, path, header, file)
        } finally {
            if (!handedOff) {
                runCatching { file.delete() }
            }
        }
    }

    private fun handleStreamChunk(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        router.onLocalStreamChunk(
            appId,
            data.getLong(ConduitProtocol.KEY_STREAM_ID),
            data.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0),
        )
    }

    private fun handleStreamClose(
        replyTo: Messenger?,
        data: Bundle,
    ) {
        val appId = registeredApp(replyTo, data) ?: return
        router.onLocalStreamClose(appId, data.getLong(ConduitProtocol.KEY_STREAM_ID))
    }

    /** The registered appId for this sender, only if the Bundle agrees with it. */
    private fun registeredApp(
        replyTo: Messenger?,
        data: Bundle,
    ): String? {
        val binder = replyTo?.binder ?: return null
        val registered = synchronized(registrationsLock) { registrations[binder]?.appId } ?: return null
        val claimed = data.getString(ConduitProtocol.KEY_APP_ID)
        return if (claimed == null || claimed == registered) registered else null
    }

    internal fun verifyCaller(
        callerPackage: String,
        sendingUid: Int,
    ): Boolean {
        if (!sameSignature(callerPackage)) return false
        if (sendingUid <= 0) return true
        val pm = context.packageManager
        val uidMatch =
            runCatching {
                pm.checkSignatures(context.applicationInfo.uid, sendingUid) ==
                    PackageManager.SIGNATURE_MATCH
            }.getOrDefault(false)
        if (!uidMatch) return false
        val uidPackages = runCatching { pm.getPackagesForUid(sendingUid) }.getOrNull()
        return uidPackages != null && callerPackage in uidPackages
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

    private fun mapNodeState(state: WearLinkState): Triple<String, String?, String?> =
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

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val TAG = "ConduitHost"
        private const val MAX_IPC_RETRIES = 4
        private const val IPC_RETRY_BASE_MS = 15L

        /** SHA-256 hex helper kept for stream bookkeeping parity with the wire layer. */
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
