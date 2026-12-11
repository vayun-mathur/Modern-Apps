package com.vayunmathur.email.sync

import android.content.Context
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.plainTextBody
import com.vayunmathur.email.data.senderDisplayName
import com.vayunmathur.email.platform.EmailManager
import com.vayunmathur.email.platform.imapServer
import com.vayunmathur.email.platform.loginUser
import com.vayunmathur.email.platform.resolveAuth
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.email.WearEmailOp
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailWatchState
import com.vayunmathur.library.wearlink.email.buildWearEmailSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicBoolean

/** Phone -> watch wire row: readable plain-text body, sender display name. */
fun EmailMessage.toWearEmail(): WearEmailMessage =
    WearEmailMessage(
        id = "$accountEmail|$folderName|$id",
        accountEmail = accountEmail,
        folderName = folderName,
        uid = id,
        sender = senderDisplayName(from).ifBlank { from },
        subject = subject,
        dateMillis = dateMillis,
        isRead = isRead,
        body = plainTextBody() ?: body ?: peekContent,
    )

/**
 * Filter phone inbox rows before building the watch snapshot: excludes snoozed
 * messages (`snoozedUntil > nowMillis`) and senders matching [blockedAddresses]
 * (case-insensitive substring match, mirroring `EmailViewModel`).
 */
internal fun filterWearInboxMessages(
    messages: List<EmailMessage>,
    blockedAddresses: Set<String>,
    nowMillis: Long,
): List<EmailMessage> {
    val normalizedBlocked = blockedAddresses.map { it.lowercase() }.filter { it.isNotBlank() }
    return messages.filter { msg ->
        if (msg.snoozedUntil > nowMillis) return@filter false
        if (normalizedBlocked.isNotEmpty()) {
            val fromLower = msg.from.lowercase()
            if (normalizedBlocked.any { fromLower.contains(it) }) return@filter false
        }
        true
    }
}

/**
 * Phone side of Email wear sync over the Watch conduit client: bounded
 * inbox snapshot as a data item, watch state as a data item, and
 * mark-read ops / snapshot requests as messages. Republishes on conduit
 * Connected, on debounced Room inbox changes while Connected, on watch
 * request, and on the sync-trigger intent. With the Watch app absent the
 * node reports NotInstalled/Unavailable and the sync stays idle.
 */
@OptIn(FlowPreview::class)
class WearEmailSync private constructor(
    context: Context,
) {
    companion object {
        private const val TAG = "WearEmailSync"
        private const val INBOX_PUSH_DEBOUNCE_MS = 1_500L
        private const val DEFAULT_AWAIT_BOUND_TIMEOUT_MS = 7_000L

        /** Fetch headroom above [WearEmailProtocol.MAX_MESSAGES] for blocked-sender filtering. */
        internal const val WEAR_QUERY_LIMIT = WearEmailProtocol.MAX_MESSAGES * 2

        @Volatile private var instance: WearEmailSync? = null

        fun get(context: Context): WearEmailSync =
            instance ?: synchronized(this) {
                instance ?: WearEmailSync(context.applicationContext).also { instance = it }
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
                if (path != WearEmailProtocol.WATCH_STATE_PATH) return
                runCatching { WearEmailProtocol.json.decodeFromString<WearEmailWatchState>(body.decodeToString()) }
            }

            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (OpenOnPhoneContract.isOpenOnPhonePath(path)) {
                    OpenOnPhoneLauncher.launch(
                        appContext,
                        com.vayunmathur.email.MainActivity::class.java,
                        body.decodeToString(),
                    )
                    return
                }
                when (path) {
                    WearEmailProtocol.REQUEST_SYNC_PATH -> scope.launch { publishSnapshot() }
                    WearEmailProtocol.OP_PATH -> {
                        val op =
                            runCatching {
                                WearEmailProtocol.json.decodeFromString<WearEmailOp>(
                                    body.decodeToString(),
                                )
                            }.getOrNull()
                                ?: return
                        scope.launch {
                            val localUpdated =
                                syncMutex.withLock {
                                    val ok = applyWearOpLocal(op)
                                    if (ok) publishSnapshotLocked()
                                    ok
                                }
                            if (localUpdated) syncSeenFlagToImap(op)
                        }
                    }
                }
            }
        }
    private val node =
        WearLinkClientNode(appContext, ConduitProtocol.routeKey(WearEmailProtocol.SNAPSHOT_PATH), listener)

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

    /** Push the current snapshot now (sync-trigger intent / watch request path). */
    fun triggerPush() {
        scope.launch { publishSnapshot() }
    }

    fun syncNow() = triggerPush()

    suspend fun publishSnapshot(): Boolean = syncMutex.withLock { publishSnapshotLocked() }

    private suspend fun publishSnapshotLocked(): Boolean {
        val now = System.currentTimeMillis()
        val repo = EmailRepository.get(appContext)
        val rows =
            try {
                repo.queries.getRecentUnsnoozedInboxMessages(now, WEAR_QUERY_LIMIT)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Log.status(TAG, "inbox query failed: ${t.message}")
                return false
            }
        val blocked =
            try {
                repo.accounts
                    .getBlockedSendersFlow()
                    .first()
                    .map { it.address }
                    .toSet()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status(TAG, "blocked senders query failed: ${ignored.message}", ignored)
                emptySet()
            }
        val filtered = filterWearInboxMessages(rows, blocked, now)
        val snapshot = buildWearEmailSnapshot(filtered.map { it.toWearEmail() }, now)
        val sent =
            node.putData(
                WearEmailProtocol.SNAPSHOT_PATH,
                WearEmailProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
        if (!sent) Log.status(TAG, "publish not delivered (conduit link not connected)")
        return sent
    }

    private fun startInboxObserver() {
        stopInboxObserver()
        inboxObserverJob =
            scope.launch {
                val flow =
                    try {
                        val repo = EmailRepository.get(appContext)
                        combine(
                            repo.queries.observeRecentInboxPreviews(WEAR_QUERY_LIMIT),
                            repo.accounts.getBlockedSendersFlow(),
                        ) { previews, blocked -> previews to blocked }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        Log.status(TAG, "inbox observer unavailable: ${t.message}")
                        return@launch
                    }
                flow
                    .distinctUntilChanged()
                    .drop(1)
                    .debounce(INBOX_PUSH_DEBOUNCE_MS)
                    .catch { failure ->
                        if (failure is CancellationException) throw failure
                        Log.status(TAG, "inbox observer failed: ${failure.message}")
                    }.collect {
                        if (node.isConnected) publishSnapshot()
                    }
            }
    }

    private fun stopInboxObserver() {
        inboxObserverJob?.cancel()
        inboxObserverJob = null
    }

    /** Apply one watch mark-read op locally in Room. */
    internal suspend fun applyWearOpLocal(op: WearEmailOp): Boolean =
        try {
            EmailRepository
                .get(appContext)
                .messages
                .updateReadStatus(op.accountEmail, op.folderName, op.uid, op.read)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.status(TAG, "mark-read failed: ${t.message}")
            false
        }

    /** Mirror the local read-state flip to IMAP without blocking snapshot publication. */
    private suspend fun syncSeenFlagToImap(op: WearEmailOp) {
        val repo = EmailRepository.get(appContext)
        val account = try {
            repo.accounts.getAccounts().firstOrNull { it.email == op.accountEmail }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            Log.status(TAG, "account lookup for IMAP seen sync failed: ${ignored.message}", ignored)
            null
        } ?: return
        try {
            EmailManager().setSeenFlag(
                account.imapServer(),
                account.loginUser(),
                account.resolveAuth(appContext),
                op.folderName,
                op.uid,
                op.read,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            Log.status(TAG, "IMAP seen sync failed: ${ignored.message}", ignored)
        }
    }

    /** Apply one watch mark-read op: local DB first, then the IMAP seen flag. */
    internal suspend fun applyWearOp(op: WearEmailOp): Boolean {
        if (!applyWearOpLocal(op)) return false
        syncSeenFlagToImap(op)
        return true
    }
}
