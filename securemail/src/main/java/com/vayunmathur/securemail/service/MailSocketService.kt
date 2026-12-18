package com.vayunmathur.securemail.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.util.ensureNotificationChannel
import com.vayunmathur.securemail.data.Identities
import com.vayunmathur.securemail.data.InboundStore
import com.vayunmathur.securemail.network.MailSocket
import com.vayunmathur.securemail.platform.FormFactor
import com.vayunmathur.securemail.sync.WearSecureMailSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Persistent foreground service owning the mail relay socket — the SecureMail
 * twin of FindFamily's LocationTrackingService socket ownership. Started after
 * unlock (or boot, when an identity exists); the socket self-heals with
 * 1s→30s backoff and drains backlog on every (re)SUB.
 *
 * Ownership split with MailSyncWorker: this service owns the live socket
 * while it is running. The 15-minute worker is only a background backstop —
 * when no service/socket is connected it nudges the shared socket loop awake
 * briefly to drain backlog, and it never stops the loop (see its header).
 * The two do different jobs, so both are kept.
 */
class MailSocketService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(
            CHANNEL_ID,
            "SecureMail relay",
            android.app.NotificationManager.IMPORTANCE_LOW,
        )
        // Typed overload (required on API 34+): the manifest declares
        // foregroundServiceType="dataSync" for this service, so pass the
        // matching DATA_SYNC type instead of the untyped call.
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (!FormFactor.isWatch(this)) {
            WearSecureMailSync.get(this).start()
        }
        val ctx = this
        // Ensure first-party TLS pins are installed even when started by
        // BootReceiver before MainActivity has ever run in this process.
        NetworkClient.init(applicationContext, TrustBundle.FIRST_PARTY)
        // The socket runs even before an address is claimed: onboarding claims
        // over it, and every (re)connect SUBs all active identities.
        MailSocket.start(
            scope = scope,
            identities = {
                Identities.active(ctx).map { MailSocket.IdentitySnapshot(it.address, it.publicArmor) }
            },
            sign = { address, payload -> Identities.sign(ctx, address, payload) },
            onMessage = { msg ->
                // Single choke point (decrypt-on-arrival + vault write),
                // shared with the background sync worker.
                InboundStore.store(ctx, msg)
            },
        )
    }

    override fun onDestroy() {
        MailSocket.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(): android.app.Notification {
        // Tap opens the app: the ongoing foreground notification was a dead tap before.
        val contentIntent = android.app.PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, com.vayunmathur.securemail.MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SecureMail relay")
            .setContentText("Listening for encrypted mail")
            .setContentIntent(contentIntent)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
        return builder.build()
    }

    /** Shared constants and helpers for MailSocketService. */
    companion object {
        private const val CHANNEL_ID = "securemail_relay"
        private const val NOTIFICATION_ID = 4101

        fun start(context: Context) {
            val intent = Intent(context, MailSocketService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MailSocketService::class.java))
        }
    }
}
