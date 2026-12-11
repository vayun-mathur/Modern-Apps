package com.vayunmathur.securemail.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.securemail.WearSecureMailOp
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.library.wearlink.securemail.WearSecureMailWatchState
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import com.vayunmathur.library.wearlink.securemail.buildWearSecureMailSnapshot
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailRepository
import com.vayunmathur.securemail.data.StoredMessagePreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Convert a phone inbox preview to watch metadata.
 *
 * Security invariant: for PGP-encrypted messages (`!unencrypted`), [StoredMessagePreview.from]
 * is the decrypted sender address extracted from inside the PGP payload and MUST NEVER leave
 * the phone or be persisted in plaintext on the watch — send `""` instead.
 */
internal fun StoredMessagePreview.toWearSecureMessage(): WearSecureMessage =
    WearSecureMessage(
        id = id,
        sender = if (unencrypted) from else "",
        dateMillis = dateMillis,
        isRead = isRead,
        folder = folder.name,
        hasDecryptedBody = hasDecryptedBody,
        unencrypted = unencrypted,
    )

/**
 * Phone side of SecureMail wear sync. Publishes envelope metadata only:
 * decrypted subject/body/preview and decrypted PGP sender addresses never
 * leave the phone (keys and the biometric-gated passphrase stay here too).
 * Mark-read ops apply via the message DAO; no decryption is needed or
 * performed for them.
 */
@OptIn(FlowPreview::class)
class WearSecureMailSync private constructor(
    context: Context,
) {
    /** Shared singleton accessor and debounce constants for [WearSecureMailSync]. */
    companion object {
        private const val TAG = "WearSecureMailSync"
        private const val INBOX_PUSH_DEBOUNCE_MS = 1_500L
        private const val DEFAULT_AWAIT_BOUND_TIMEOUT_MS = 7_000L

        @Volatile private var instance: WearSecureMailSync? = null

        fun get(context: Context): WearSecureMailSync =
            instance ?: synchronized(this) {
                instance ?: WearSecureMailSync(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val collectorStarted = AtomicBoolean(false)
    private var inboxObserverJob: Job? = null

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearSecureMailProtocol.WATCH_STATE_PATH) return
                runCatching {
                    WearSecureMailProtocol.json.decodeFromString<WearSecureMailWatchState>(
                        body.decodeToString(),
                    )
                }.onFailure { e -> Log.status(TAG, "ignoring malformed watch state", e) }
            }

            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (OpenOnPhoneContract.isOpenOnPhonePath(path)) {
                    OpenOnPhoneLauncher.launch(
                        appContext,
                        com.vayunmathur.securemail.MainActivity::class.java,
                        body.decodeToString(),
                    )
                    return
                }
                when (path) {
                    WearSecureMailProtocol.REQUEST_SYNC_PATH -> scope.launch { publishSnapshot() }
                    WearSecureMailProtocol.OP_PATH -> {
                        val op =
                            runCatching {
                                WearSecureMailProtocol.json.decodeFromString<WearSecureMailOp>(
                                    body.decodeToString(),
                                )
                            }.onFailure { e ->
                                Log.status(TAG, "ignoring malformed wear op", e)
                            }.getOrNull()
                                ?: return
                        scope.launch {
                            syncMutex.withLock {
                                if (applyWearOp(op)) publishSnapshotLocked()
                            }
                        }
                    }
                }
            }
        }
    private val node =
        WearLinkClientNode(appContext, ConduitProtocol.routeKey(WearSecureMailProtocol.SNAPSHOT_PATH), listener)

    @Synchronized
    fun start() {
        if (collectorStarted.compareAndSet(false, true)) {
            scope.launch {
                var wasConnected = false
                node.state.collect { state ->
                    val connected = state is WearLinkState.Connected
                    if (connected && !wasConnected) {
                        publishSnapshot()
                        startInboxObserver()
                    } else if (!connected && wasConnected) {
                        stopInboxObserver()
                    }
                    wasConnected = connected
                }
            }
        }
        node.start()
    }

    /** Start if needed, await conduit binding up to [timeoutMs], and publish the snapshot inline. */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_AWAIT_BOUND_TIMEOUT_MS): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) return false
        return publishSnapshot()
    }

    fun triggerPush() {
        scope.launch { publishSnapshot() }
    }

    fun syncNow() = triggerPush()

    suspend fun publishSnapshot(): Boolean = syncMutex.withLock { publishSnapshotLocked() }

    // SQLCipher/Room can fail with various database or keystore exceptions when locked; return false so sync retries.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun publishSnapshotLocked(): Boolean {
        val previews =
            try {
                MailRepository
                    .get(appContext)
                    .messageDao()
                    .observeFolder(MailFolder.INBOX)
                    .first()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.status(TAG, "inbox query failed", e)
                return false
            }
        val rows = previews.map { it.toWearSecureMessage() }
        val snapshot = buildWearSecureMailSnapshot(rows, System.currentTimeMillis())
        val sent =
            node.putData(
                WearSecureMailProtocol.SNAPSHOT_PATH,
                WearSecureMailProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
        if (!sent) Log.status(TAG, "publish not delivered (conduit link not connected)")
        return sent
    }

    // Room/SQLCipher may be unavailable before unlock; log and skip observer until reconnect.
    @Suppress("TooGenericExceptionCaught")
    private fun startInboxObserver() {
        stopInboxObserver()
        inboxObserverJob =
            scope.launch {
                val flow =
                    try {
                        MailRepository
                            .get(appContext)
                            .messageDao()
                            .observeFolder(MailFolder.INBOX)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        Log.status(TAG, "inbox observer unavailable", e)
                        return@launch
                    }
                flow
                    .distinctUntilChanged()
                    .drop(1)
                    .debounce(INBOX_PUSH_DEBOUNCE_MS)
                    .catch { failure ->
                        if (failure is CancellationException) throw failure
                        Log.status(TAG, "inbox observer failed", failure)
                    }.collect {
                        if (node.isConnected) publishSnapshot()
                    }
            }
    }

    private fun stopInboxObserver() {
        inboxObserverJob?.cancel()
        inboxObserverJob = null
    }

    // Room/SQLCipher failures keep the watch op pending for retry on next sync.
    @Suppress("TooGenericExceptionCaught")
    internal suspend fun applyWearOp(op: WearSecureMailOp): Boolean =
        try {
            MailRepository.get(appContext).messageDao().setRead(listOf(op.messageId), op.read)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.status(TAG, "mark-read failed", e)
            false
        }
}
