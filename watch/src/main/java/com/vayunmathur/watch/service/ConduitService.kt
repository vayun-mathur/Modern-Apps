package com.vayunmathur.watch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.conduit.ConduitHost
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.library.wearlink.conduit.ConduitStartMode
import com.vayunmathur.library.wearlink.conduit.ForegroundPromotion
import com.vayunmathur.library.wearlink.conduit.startWithForegroundFallback
import com.vayunmathur.watch.MainActivity
import com.vayunmathur.watch.R
import com.vayunmathur.watch.data.WatchPrefs
import com.vayunmathur.watch.platform.OpenOnPhoneNotifier
import com.vayunmathur.watch.platform.WatchRageshakeNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class ConduitSelfStartAction {
    SKIP,
    PLAIN_ONLY,
    FOREGROUND_WITH_FALLBACK,
}

internal fun selectConduitSelfStartAction(
    permissionGranted: Boolean,
    alreadyForeground: Boolean,
): ConduitSelfStartAction =
    when {
        alreadyForeground -> ConduitSelfStartAction.SKIP
        !permissionGranted -> ConduitSelfStartAction.PLAIN_ONLY
        else -> ConduitSelfStartAction.FOREGROUND_WITH_FALLBACK
    }

internal fun shouldStartConduitOnResume(
    permissionGranted: Boolean,
    linkState: String,
): Boolean =
    permissionGranted &&
        (linkState == ConduitProtocol.STATUS_STOPPED || linkState == ConduitProtocol.STATUS_PERMISSION_MISSING)

/**
 * Foreground host for the one WearLink conduit on this device.
 *
 * Exported but bound only under the signature permission
 * com.vayunmathur.watch.permissions.CONDUIT (declared in this app's
 * manifest; the peer Watch app declares the same permission so the
 * platform signature check is symmetric). Started on boot by
 * BootReceiver and on first bind; the foreground notification keeps
 * the RFCOMM link alive while any client is bound.
 *
 * Foreground promotion is best-effort: on API 31+ a background start
 * (boot, package replacement, bind) may be denied foreground state.
 * Denial never stops this service — the dial loop and the sync
 * scheduler keep running in a plain started/bound service and
 * promotion retries on the next start command or bind.
 */
class ConduitService : Service() {
    private lateinit var host: ConduitHost
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var syncScheduler: ConduitSyncScheduler

    private val foregroundPromotion =
        ForegroundPromotion {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        }

    override fun onCreate() {
        super.onCreate()
        host =
            ConduitHost(
                applicationContext,
                WearLinkRole.PHONE,
                onOpenOnPhoneFallback = { targetPackage, entityId, launchIntent ->
                    OpenOnPhoneNotifier.post(applicationContext, targetPackage, entityId, launchIntent)
                },
                onWatchRageshakeReceived = {
                    WatchRageshakeNotifier.post(applicationContext)
                },
            )
        // The media bridge is a conduit client of this host (appId
        // mediacontrols). Start it with the host, not only from the
        // transient MainActivity or the notification listener: after
        // install, reboot or process death the host runs (boot, other
        // apps binding, the watch link) while neither of those has run,
        // and an unregistered bridge can neither publish its snapshot
        // (the host drops sends from unregistered clients) nor receive
        // watch ops. The watch half starts its bridge the same way.
        MediaSessionBridge.start(applicationContext)
        WatchFacesBridge.start(applicationContext)
        syncScheduler = ConduitSyncScheduler(applicationContext, scope)
        createChannel()
        // Start the loops on creation, not only on a start command: a
        // service created by a client bind must run its dial loop and
        // sync scheduler even if foreground start-command delivery is
        // delayed or denied.
        val initialSnapshot = ConduitRuntime.state.value
        host.start()
        syncScheduler.start()
        // Promote as early as possible (see the wear half): a
        // foreground-launched service must reach startForeground
        // promptly; denial leaves the dial loop running.
        tryPromoteForeground()
        if (!_hasLoaded.value) {
            scope.launch {
                try {
                    withTimeoutOrNull(INITIAL_SNAPSHOT_WAIT_MS) {
                        ConduitRuntime.state.first { it != initialSnapshot }
                    }
                } finally {
                    markLoaded()
                }
            }
        }
        // Any live RFCOMM connection proves the watch companion is installed;
        // persist setup completion so existing or re-bound watches never reopen
        // the first-run setup wall.
        scope.launch {
            ConduitRuntime.state.first { it.linkState == ConduitProtocol.STATUS_CONNECTED }
            runCatching { WatchPrefs.markSetupComplete(applicationContext) }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        tryPromoteForeground()
        if (intent?.action == ACTION_RECONNECT) {
            host.stop()
        }
        host.start()
        // The sync scheduler runs regardless of foreground state:
        // background denial must not silence periodic sync.
        syncScheduler.start()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        tryPromoteForeground()
        ensureStarted()
        return host.messenger.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        host.clearClients()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        MediaSessionBridge.stop()
        WatchFacesBridge.stop()
        host.stop()
        super.onDestroy()
    }

    /**
     * Attempt foreground promotion. Requires [WearLinkPermissions.isGranted]
     * because API 34+ `connectedDevice` foreground services throw
     * `SecurityException` without `BLUETOOTH_CONNECT`. Failure is logged and
     * swallowed: it must never stop the service, or the dial loop and sync
     * scheduler launched in [onCreate] would die with it.
     */
    private fun tryPromoteForeground() {
        if (!WearLinkPermissions.isGranted(this)) return
        if (!foregroundPromotion.tryPromote()) {
            Log.status(TAG, "foreground promotion denied; conduit keeps running non-foreground")
        }
    }

    /**
     * Guarded self-start so the service stays started after unbind. Never
     * calls `startForegroundService` when `BLUETOOTH_CONNECT` is missing,
     * because `startForeground(CONNECTED_DEVICE)` would fail with
     * `SecurityException` and trigger `ForegroundServiceDidNotStartInTimeException`.
     */
    private fun ensureStarted() {
        val intent = Intent(this, ConduitService::class.java)
        when (selectConduitSelfStartAction(WearLinkPermissions.isGranted(this), foregroundPromotion.isForeground)) {
            ConduitSelfStartAction.SKIP -> return
            ConduitSelfStartAction.PLAIN_ONLY ->
                runCatching { startService(intent) }
                    .onFailure { Log.status(TAG, "conduit plain self-start denied; bound service keeps running") }
            ConduitSelfStartAction.FOREGROUND_WITH_FALLBACK -> {
                val mode =
                    startWithForegroundFallback(
                        foregroundStart = { ContextCompat.startForegroundService(this, intent) },
                        plainStart = { startService(intent) },
                    )
                if (mode == ConduitStartMode.FAILED) {
                    Log.status(TAG, "conduit self-start denied; bound service keeps running")
                }
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent =
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        val contentIntent =
            PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.conduit_notification_title))
            .setContentText(getString(R.string.conduit_notification_text))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.conduit_notification_title),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    /** Lifecycle entry points and startup readiness state for [ConduitService]. */
    companion object {
        private const val TAG = "WatchConduitService"
        private const val CHANNEL_ID = "watch_conduit"
        private const val NOTIFICATION_ID = 0x5743
        private const val INITIAL_SNAPSHOT_WAIT_MS = 300L

        private val _hasLoaded = MutableStateFlow(false)

        /**
         * Flips true once the conduit service has initialized and published its
         * initial snapshot (or determined that Bluetooth permission is missing
         * or service startup was denied), even when zero apps are registered.
         */
        val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

        internal fun markLoaded() {
            _hasLoaded.value = true
        }

        internal fun resetLoadedForTest() {
            _hasLoaded.value = false
        }

        /**
         * Start the conduit service (boot / first use). A foreground
         * start from a background receiver is denied on API 31+, so
         * fall back to a plain start: the service still creates its
         * host and retries promotion itself. Never throws to the
         * receiver, or boot would lose the dial loop entirely.
         */
        private const val ACTION_RECONNECT = "com.vayunmathur.watch.action.RECONNECT"

        fun start(context: Context) = startInternal(context, action = null)

        /**
         * Start the conduit service and reset any active reconnect backoff so
         * the dial loop connects immediately (used right after watch bootstrap
         * installs and launches the companion app).
         */
        fun reconnect(context: Context) = startInternal(context, action = ACTION_RECONNECT)

        private fun startInternal(
            context: Context,
            action: String?,
        ) {
            val appContext = context.applicationContext
            if (!WearLinkPermissions.isGranted(appContext)) {
                if (ConduitRuntime.state.value.linkState == ConduitProtocol.STATUS_STOPPED) {
                    ConduitRuntime.update(
                        ConduitRuntime.state.value.copy(
                            linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
                        ),
                    )
                }
                markLoaded()
                return
            }
            val intent = Intent(appContext, ConduitService::class.java).apply { this.action = action }
            val mode =
                startWithForegroundFallback(
                    foregroundStart = { ContextCompat.startForegroundService(appContext, intent) },
                    plainStart = { appContext.startService(intent) },
                )
            if (mode == ConduitStartMode.FAILED) {
                Log.status(TAG, "conduit start denied from background; will retry on next bind or launch")
                markLoaded()
            }
        }
    }
}
