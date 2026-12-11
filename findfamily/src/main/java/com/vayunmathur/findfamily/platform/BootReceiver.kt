package com.vayunmathur.findfamily.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Restarts location sharing and no-show checks after boot or app replacement. */
class BootReceiver : BroadcastReceiver() {

    // Broad catch is deliberate: boot/replace sync touches DataStore, Room,
    // and startForegroundService; failures must be logged and pending.finish()
    // must always run so the broadcast never times out.
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        // Phone experience only: on a watch the merged APK shows the wear
        // snapshot UI and never starts phone location sharing.
        if (FormFactor.isWatch(context)) return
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

    /** Logging tag for [BootReceiver]. */
    companion object {
        private const val TAG = "BootReceiver"
    }
}
