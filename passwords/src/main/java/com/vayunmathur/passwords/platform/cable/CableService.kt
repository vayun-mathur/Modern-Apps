package com.vayunmathur.passwords.platform.cable
import com.vayunmathur.passwords.R

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.vayunmathur.library.log.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.passwords.data.PasswordRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Foreground service (type `connectedDevice`) that runs a caBLE authenticator [CableSession].
 * Mirrors the FGS setup in `openassistant/util/InferenceService`. The DB must already be unlocked
 * by [CableActivity]; here it is opened via [PasswordRepository] using the cached passphrase.
 *
 * The service stops itself once the session finishes (success, cancel, or the overall timeout).
 */
class CableService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        // Ensure pinned GTS/ISRG CA trust is active even when caBLE starts in a
        // cold process without MainActivity having initialized NetworkClient.
        NetworkClient.init(applicationContext, TrustBundle.FIRST_PARTY)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val uri = intent?.getStringExtra(EXTRA_FIDO_URI)
        val userVerified = intent?.getBooleanExtra(EXTRA_USER_VERIFIED, false) ?: false
        if (uri == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!startForegroundNotification()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            var ok = false
            try {
                // Never touch PasswordRepository before the vault key has been
                // mirrored by biometric unlock: SqlCipher would mint a fresh
                // random passphrase in db_no_auth_key that does not match the DB.
                if (!DatabaseHelper(applicationContext).isKeyGenerated()) {
                    Log.error(TAG, "Vault not unlocked; cannot run caBLE session")
                    updateNotification(R.string.cable_status_failed)
                } else {
                    val qr = CableQrData.parse(uri)
                    val repository = PasswordRepository.get(applicationContext)
                    val processor = CtapProcessor(repository, userVerified)
                    val advertiser = CableAdvertiser(applicationContext)
                    val session = CableSession(qr, processor, advertiser) { updateNotification(it) }
                    ok = withTimeoutOrNull(SESSION_TIMEOUT_MS) { session.run() } ?: false
                }
            } catch (expected: CancellationException) {
                throw expected
            } catch (expected: Throwable) {
                Log.error(TAG, "caBLE session failed", expected)
            } finally {
                Log.debug(TAG, "caBLE session finished, success=$ok")
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.cable_channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(getString(R.string.cable_starting)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
            true
        } catch (expected: SecurityException) {
            Log.error(TAG, "Unable to start connectedDevice foreground service", expected)
            false
        }
    }

    private fun updateNotification(@StringRes text: Int) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(getString(text)))
    }

    private fun buildNotification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Shared constants and helpers for CableService. */
    companion object {
        const val EXTRA_FIDO_URI = "fido_uri"
        const val EXTRA_USER_VERIFIED = "user_verified"

        private const val TAG = "CableService"
        private const val CHANNEL_ID = "cable_service"
        private const val NOTIFICATION_ID = 42
        private const val SESSION_TIMEOUT_MS = 120_000L
    }
}
