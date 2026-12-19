package com.vayunmathur.findfamily.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.findfamily.sync.WatchLocationPublisher
import com.vayunmathur.findfamily.sync.WatchLocationWorker
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Restarts phone location sharing / no-show checks, or watch background location sync, after boot or app replacement. */
class BootReceiver : BroadcastReceiver() {

    // Broad catch is deliberate: boot/replace sync touches DataStore, Room,
    // WorkManager, and startForegroundService; failures must be logged and
    // pending.finish() must always run so the broadcast never times out.
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        // LOCKED_BOOT_COMPLETED is the only one of these delivered before the user unlocks,
        // and it is the whole reason this receiver is directBootAware. BOOT_COMPLETED does not
        // arrive until after the passcode, so registering for it alone meant nothing ran at all
        // between a reboot and the first unlock.
        val locked = intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        if (!locked &&
            intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        // Watch form factor never starts phone location sharing; once unlocked,
        // re-arm the periodic background watch-location worker and publish if permitted.
        if (FormFactor.isWatch(context)) {
            if (locked) return
            val appContext = context.applicationContext
            runCatching { WatchLocationWorker.enqueue(appContext) }
                .onFailure { Log.status(TAG, "watch location worker enqueue failed", it) }
            if (!WatchLocationPublisher.hasLocationPermission(appContext)) return
            val pending = goAsync()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope.launch {
                try {
                    WatchLocationPublisher.publishNowSuspend(
                        appContext,
                        force = false,
                        activeFixTimeoutOverrideMs = WATCH_BOOT_FIX_TIMEOUT_MS,
                        awaitBoundTimeoutMs = WATCH_BOOT_AWAIT_BOUND_MS,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "watch boot location publish failed", e)
                } finally {
                    pending?.finish()
                    scope.cancel()
                }
            }
            return
        }

        // Only start when fine location is granted; the sharing-enabled check
        // (and the actual start/stop) is handled by syncServiceState.
        if (!LocationServiceController.hasFineLocationPermission(context)) return
        val pending = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                // Both broadcasts fire on a normal boot. The locked pass reads only
                // device-protected state; the unlocked pass reconciles against the real thing.
                if (locked) {
                    LocationServiceController.syncServiceStateLocked(appContext)
                } else {
                    LocationServiceController.syncServiceState(appContext)
                    // Room is only readable unlocked; re-arm no-show checks here.
                    runCatching { NoShowCheckScheduler.rescheduleAll(appContext) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "boot receiver sync failed", e)
            } finally {
                pending.finish()
                scope.cancel()
            }
        }
    }

    /** Logging tag and watch-boot timeouts for [BootReceiver]. */
    companion object {
        private const val TAG = "BootReceiver"
        private const val WATCH_BOOT_FIX_TIMEOUT_MS = 5_000L
        private const val WATCH_BOOT_AWAIT_BOUND_MS = 3_000L
    }
}
