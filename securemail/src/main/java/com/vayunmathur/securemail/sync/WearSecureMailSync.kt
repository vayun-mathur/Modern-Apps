package com.vayunmathur.securemail.sync

import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.securemail.WearSecureMailOp
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.library.wearlink.securemail.WearSecureMailWatchState
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import com.vayunmathur.library.wearlink.securemail.buildWearSecureMailSnapshot
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Phone side of SecureMail wear sync. Publishes envelope metadata only:
 * decrypted subject/body/preview never leave the phone (keys and the
 * biometric-gated passphrase stay here too). Mark-read ops apply via
 * the message DAO; no decryption is needed or performed for them.
 */
class WearSecureMailSync private constructor(
    context: Context,
) {
    companion object {
        private const val TAG = "WearSecureMailSync"

        @Volatile private var instance: WearSecureMailSync? = null

        fun get(context: Context): WearSecureMailSync =
            instance ?: synchronized(this) {
                instance ?: WearSecureMailSync(context.applicationContext).also { instance = it }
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
                if (path != WearSecureMailProtocol.WATCH_STATE_PATH) return
                runCatching {
                    WearSecureMailProtocol.json.decodeFromString<WearSecureMailWatchState>(
                        body.decodeToString(),
                    )
                }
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
                                com.vayunmathur.securemail.MainActivity::class.java,
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("wear_open_id", body.decodeToString()),
                        )
                    }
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
                            }.getOrNull()
                                ?: return
                        scope.launch { if (applyWearOp(op)) publishSnapshot() }
                    }
                }
            }
        }
    private val node =
        WearLinkClientNode(appContext, ConduitProtocol.routeKey(WearSecureMailProtocol.SNAPSHOT_PATH), listener)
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

    fun triggerPush() {
        scope.launch { publishSnapshot() }
    }

    fun syncNow() = triggerPush()

    suspend fun publishSnapshot() {
        val previews =
            runCatching {
                MailRepository
                    .get(appContext)
                    .messageDao()
                    .observeFolder(MailFolder.INBOX)
                    .first()
            }.getOrDefault(emptyList())
        val rows =
            previews.map { p ->
                WearSecureMessage(
                    id = p.id,
                    sender = p.from,
                    dateMillis = p.dateMillis,
                    isRead = p.isRead,
                    folder = p.folder.name,
                    hasDecryptedBody = p.hasDecryptedBody,
                    unencrypted = p.unencrypted,
                )
            }
        val snapshot = buildWearSecureMailSnapshot(rows, System.currentTimeMillis())
        val sent =
            node.putData(
                WearSecureMailProtocol.SNAPSHOT_PATH,
                WearSecureMailProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
        if (!sent) Log.status(TAG, "publish not delivered (conduit link not connected)")
    }

    internal suspend fun applyWearOp(op: WearSecureMailOp): Boolean =
        runCatching { MailRepository.get(appContext).messageDao().setRead(listOf(op.messageId), op.read) }
            .onFailure { Log.status(TAG, "mark-read failed: ${it.message}") }
            .isSuccess
}
