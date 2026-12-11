package com.vayunmathur.share.platform.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.share.platform.ShareShortcuts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "ShareBootReceiver"

/**
 * Restores receiving after a reboot or an app update, if the tile left it on.
 *
 * The flag is the source of truth, so this only has to reconcile:
 * [ShareReceiveController.syncServiceState] decides whether to start anything.
 */
class ShareBootReceiver : BroadcastReceiver() {
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val pending = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                // Keep the Direct Share row present without waiting for the app to be opened.
                ShareShortcuts.publish(appContext)
                ShareReceiveController.syncServiceState(appContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "boot reconciliation failed", e)
            } finally {
                pending.finish()
                scope.cancel()
            }
        }
    }
}
