package com.vayunmathur.launcher.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.launcher.platform.FormFactor
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.launcher.WearLauncherProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Decides whether an incoming intent is this app's sync trigger and,
 * if so, invokes [publish]. Pure (no Android types) so the decision is
 * unit-tested; the receiver below supplies the platform values.
 */
object ConduitSyncTriggerHandler {
    /** Conduit appId this app pushes under (first segment of its snapshot paths). */
    val APP_ID: String = ConduitProtocol.routeKey(WearLauncherProtocol.FAVORITES_PATH)

    /**
     * True (and [publish] invoked) only for the [ConduitSync.ACTION]
     * intent addressed to [APP_ID] on a non-watch device; anything else is ignored.
     */
    fun handle(
        action: String?,
        appId: String?,
        isWatch: Boolean = false,
        publish: () -> Unit,
    ): Boolean {
        if (isWatch) return false
        if (!ConduitSync.isTrigger(action, appId, APP_ID)) return false
        publish()
        return true
    }
}

/**
 * Receiver for the Watch conduit's scheduled push sync: the phone
 * Watch app fires [ConduitSync.ACTION] (signature permission
 * [ConduitSync.PERMISSION], package-addressed to this app) meaning
 * "push your current snapshot to your watch counterpart now". The
 * response awaits conduit bind and publishes directly inside [goAsync]
 * before calling `pending.finish()` — never a UI or a user prompt, and
 * ignored on watches where this APK runs the watch side.
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        val handled =
            ConduitSyncTriggerHandler.handle(
                intent.action,
                intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
                isWatch = false,
            ) {
                val pending = goAsync()
                val appContext = context.applicationContext
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scope.launch {
                    try {
                        runCatching {
                            val sync = WearLauncherSync.get(appContext)
                            sync.awaitBoundAndPublish(timeoutMs = SYNC_BIND_TIMEOUT_MS)
                        }.onFailure { error ->
                            if (error is CancellationException) throw error
                            Log.status(TAG, "sync trigger publish failed: ${error.message}")
                        }
                    } finally {
                        pending.finish()
                        scope.cancel()
                    }
                }
            }
        if (!handled) return
    }

    /** Constants for [ConduitSyncTriggerReceiver]. */
    companion object {
        private const val TAG = "ConduitSyncTrigger"
        internal const val SYNC_BIND_TIMEOUT_MS = 7_000L
    }
}
