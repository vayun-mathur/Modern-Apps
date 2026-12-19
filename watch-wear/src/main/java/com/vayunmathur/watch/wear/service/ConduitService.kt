package com.vayunmathur.watch.wear.service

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
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.intents.WatchWearEntryIntents
import com.vayunmathur.watch.wear.ui.WearMainActivity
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
 * Denial never stops this service — the accept loop keeps listening
 * as a plain started/bound service and promotion retries on the next
 * start command or bind.
 */
class ConduitService : Service() {
    private lateinit var host: ConduitHost
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        host = ConduitHost(applicationContext, WearLinkRole.WATCH)
        activeHost = host
        MediaControlsBridge.start(applicationContext)
        WatchFacesBridge.start(applicationContext)
        createChannel()
        // Start the accept loop on creation, not only on a start command:
        // without the RFCOMM listener there is no SDP record for the
        // phone to verify, so a bind-created service must listen too.
        val initialSnapshot = ConduitRuntime.state.value
        host.start()
        // Promote as early as possible: a service launched through
        // startForegroundService must reach startForeground promptly,
        // and a foreground-state start should win immediately. Denial
        // leaves the started host listening (see class doc).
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
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (!WatchWearEntryIntents.isSupportedConduitIntent(intent)) {
            Log.status(TAG, "Ignoring unexpected conduit start action: ${intent?.action}")
            return START_STICKY
        }
        tryPromoteForeground()
        host.start()
        // Sticky even while non-foreground: a killed plain-started
        // service must be recreated so the listener comes back.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (!WatchWearEntryIntents.isSupportedConduitIntent(intent)) {
            Log.status(TAG, "Refusing conduit bind for unexpected action: ${intent?.action}")
            return null
        }
        tryPromoteForeground()
        // Ensure the service outlives the bind, promoting when the
        // platform allows it and plain-starting when it does not.
        // The binder is returned either way.
        ensureStarted()
        return host.messenger.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (::host.isInitialized) {
            host.clearClients()
        }
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        MediaControlsBridge.stop()
        WatchFacesBridge.stop()
        if (::host.isInitialized) {
            if (activeHost === host) activeHost = null
            host.stop()
        }
        super.onDestroy()
    }

    /**
     * Attempt foreground promotion. Requires [WearLinkPermissions.isGranted]
     * because API 34+ `connectedDevice` foreground services throw
     * `SecurityException` without `BLUETOOTH_CONNECT`. Failure is logged and
     * swallowed: it must never stop the service, or the RFCOMM listener that
     * [ConduitHost.start] launched in [onCreate] would die with it.
     */
    private fun tryPromoteForeground() {
        if (!WearLinkPermissions.isGranted(this)) return
        if (!foregroundPromotion.tryPromote()) {
            Log.status(TAG, "foreground promotion denied; conduit keeps listening non-foreground")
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
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, WearMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.conduit_notification_title))
            .setContentText(getString(R.string.conduit_notification_text))
            .setContentIntent(open)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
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

    /** Lifecycle start helper and initial-load state exposed to [WearMainActivity]. */
    companion object {
        private const val TAG = "WatchConduitService"
        private const val CHANNEL_ID = "watch_conduit"
        private const val NOTIFICATION_ID = 0x5743
        private const val INITIAL_SNAPSHOT_WAIT_MS = 300L

        @Volatile
        private var activeHost: ConduitHost? = null

        /** Send a zipped watch diagnostic report over the active WearLink conduit to the phone. */
        fun sendBugReport(context: Context): Boolean = activeHost?.sendWatchRageshake(context.applicationContext) ?: false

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
         * receiver, or boot would lose the listener entirely.
         */
        fun start(context: Context) {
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
            val intent = Intent(appContext, ConduitService::class.java)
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
