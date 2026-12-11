package com.vayunmathur.email.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import androidx.core.app.NotificationManagerCompat
import com.vayunmathur.email.platform.EmailManager
import com.vayunmathur.email.platform.resolveAuth
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.platform.imapServer
import com.vayunmathur.email.platform.loginUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Handles "Mark read" / "Delete" action buttons on new-mail notifications.
 * Performs the local DB change and syncs to the IMAP server off the main thread.
 */
class EmailNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.getStringExtra(EXTRA_ACTION) ?: return
        val accountEmail = intent.getStringExtra(EXTRA_ACCOUNT) ?: return
        val folderName = intent.getStringExtra(EXTRA_FOLDER) ?: return
        val uid = intent.getLongExtra(EXTRA_UID, -1L)
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
        if (uid < 0) return

        val pending: PendingResult? = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                withTimeout(BROADCAST_TIMEOUT_MS) {
                    val db = EmailRepository.get(context).getDatabase()
                    val accountDao = db.accountDao()
                    val messageDao = db.messageDao()
                    val account = accountDao.getAccountByEmail(accountEmail)
                    val manager = EmailManager()
                    when (action) {
                        ACTION_MARK_READ -> {
                            messageDao.updateReadStatus(accountEmail, folderName, uid, true)
                            NotificationManagerCompat.from(context).cancel(notifId)
                            EmailNotifications.cancelSummaryIfNoChildren(context, accountEmail)
                            account?.let {
                                manager.setSeenFlag(
                                    it.imapServer(),
                                    it.loginUser(),
                                    it.resolveAuth(context),
                                    folderName,
                                    uid,
                                    true,
                                )
                            }
                        }
                        ACTION_DELETE -> {
                            // Tombstone like EmailViewModel.deleteMessage: without
                            // it, a failed/lagging server expunge lets the next
                            // sync re-insert the message the user just deleted.
                            messageDao.deleteMessageRow(accountEmail, folderName, uid, tombstone = true)
                            NotificationManagerCompat.from(context).cancel(notifId)
                            EmailNotifications.cancelSummaryIfNoChildren(context, accountEmail)
                            account?.let {
                                manager.deleteMessage(
                                    it.imapServer(),
                                    it.loginUser(),
                                    it.resolveAuth(context),
                                    folderName,
                                    uid,
                                )
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status("EmailNotifAction", "Action $action failed: ${ignored.message}", ignored)
            } finally {
                pending?.finish()
                scope.cancel()
            }
        }
    }

    /** Holds broadcast action and extra keys for notification actions. */
    companion object {
        private const val BROADCAST_TIMEOUT_MS = 9_000L
        const val ACTION_MARK_READ = "com.vayunmathur.email.MARK_READ"
        const val ACTION_DELETE = "com.vayunmathur.email.DELETE"
        const val EXTRA_ACTION = "action"
        const val EXTRA_ACCOUNT = "accountEmail"
        const val EXTRA_FOLDER = "folderName"
        const val EXTRA_UID = "uid"
        const val EXTRA_NOTIF_ID = "notifId"

        fun intent(
            context: Context,
            action: String,
            accountEmail: String,
            folderName: String,
            uid: Long,
            notifId: Int,
        ): Intent =
            Intent(context, EmailNotificationActionReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_ACTION, action)
                putExtra(EXTRA_ACCOUNT, accountEmail)
                putExtra(EXTRA_FOLDER, folderName)
                putExtra(EXTRA_UID, uid)
                putExtra(EXTRA_NOTIF_ID, notifId)
            }
    }
}
