package com.vayunmathur.email.sync

import android.content.Context
import android.content.Intent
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
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.email.WearEmailOp
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailWatchState
import com.vayunmathur.library.wearlink.email.buildWearEmailSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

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
 * Phone side of Email wear sync over the Watch conduit client: bounded
 * inbox snapshot as a data item, watch state as a data item, and
 * mark-read ops / snapshot requests as messages. Republishes on conduit
 * Connected, on request, and on the sync-trigger intent; inbox changes
 * while this process lives republish through [triggerPush] callers.
 * With the Watch app absent the node reports NotInstalled/Unavailable
 * and the sync stays idle.
 */
class WearEmailSync private constructor(
    context: Context,
) {
    companion object {
        private const val TAG = "WearEmailSync"

        @Volatile private var instance: WearEmailSync? = null

        fun get(context: Context): WearEmailSync =
            instance ?: synchronized(this) {
                instance ?: WearEmailSync(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
                if (path.endsWith("/open-on-phone")) {
                    runCatching {
                        appContext.startActivity(
                            Intent(
                                appContext,
                                com.vayunmathur.email.MainActivity::class.java,
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("wear_open_id", body.decodeToString()),
                        )
                    }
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
                        scope.launch { if (applyWearOp(op)) publishSnapshot() }
                    }
                }
            }
        }
    private val node =
        WearLinkClientNode(appContext, ConduitProtocol.routeKey(WearEmailProtocol.SNAPSHOT_PATH), listener)
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            var wasConnected = false
            node.state.collect { state ->
                val connected = state is WearLinkState.Connected
                if (connected && !wasConnected) publishSnapshot()
                wasConnected = connected
            }
        }
        node.start()
    }

    /** Push the current snapshot now (sync-trigger intent / watch request path). */
    fun triggerPush() {
        scope.launch { publishSnapshot() }
    }

    fun syncNow() = triggerPush()

    suspend fun publishSnapshot() {
        val rows =
            runCatching {
                EmailRepository
                    .get(
                        appContext,
                    ).queries
                    .getRecentUnifiedMessages()
            }.getOrDefault(emptyList())
        val snapshot = buildWearEmailSnapshot(rows.map { it.toWearEmail() }, System.currentTimeMillis())
        val sent =
            node.putData(
                WearEmailProtocol.SNAPSHOT_PATH,
                WearEmailProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
        if (!sent) Log.status(TAG, "publish not delivered (conduit link not connected)")
    }

    /** Apply one watch mark-read op: local DB first, then the IMAP seen flag, mirroring EmailViewModel.markAsRead. */
    internal suspend fun applyWearOp(op: WearEmailOp): Boolean {
        val repo = EmailRepository.get(appContext)
        runCatching { repo.messages.updateReadStatus(op.accountEmail, op.folderName, op.uid, op.read) }
            .onFailure {
                Log.status(TAG, "mark-read failed: ${it.message}")
                return false
            }
        val account =
            runCatching { repo.accounts.getAccounts().firstOrNull { it.email == op.accountEmail } }
                .getOrNull()
        if (account != null) {
            runCatching {
                EmailManager().setSeenFlag(
                    account.imapServer(),
                    account.loginUser(),
                    account.resolveAuth(appContext),
                    op.folderName,
                    op.uid,
                    op.read,
                )
            }.onFailure { Log.status(TAG, "IMAP seen sync failed: ${it.message}") }
        }
        return true
    }
}
