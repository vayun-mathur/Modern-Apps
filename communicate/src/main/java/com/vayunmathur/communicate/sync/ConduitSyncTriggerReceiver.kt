package com.vayunmathur.communicate.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.communicate.data.WearCommunicateSync
import com.vayunmathur.communicate.ui.FormFactor
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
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
    val APP_ID: String = ConduitProtocol.routeKey(WearCommunicateProtocol.SNAPSHOT_PATH)

    /**
     * True (and [publish] invoked) only for the [ConduitSync.ACTION]
     * intent addressed to [APP_ID] on a phone; watches and anything else are ignored.
     */
    fun handle(
        action: String?,
        appId: String?,
        isWatch: Boolean = false,
        publish: () -> Unit,
    ): Boolean {
        if (isWatch || !ConduitSync.isTrigger(action, appId, APP_ID)) return false
        publish()
        return true
    }
}

/**
 * Receiver for the Watch conduit's scheduled push sync: the phone
 * Watch app fires [ConduitSync.ACTION] (signature permission
 * [ConduitSync.PERMISSION], package-addressed to this app) meaning
 * "push your current snapshot to your watch counterpart now". The
 * response awaits conduit binding/connection and calls
 * [WearCommunicateSync.syncNowSuspending] directly inside [goAsync]
 * before `pending.finish()`, never a UI or a user prompt. Early-returns
 * on watches, which receive snapshots instead of publishing them.
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        val handled =
            ConduitSyncTriggerHandler.handle(
                action = intent.action,
                appId = intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
                isWatch = false,
            ) {
                val pending = goAsync()
                val appContext = context.applicationContext
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scope.launch {
                    try {
                        WearCommunicateSync.get(appContext).syncNowSuspending()
                    } finally {
                        pending.finish()
                        scope.cancel()
                    }
                }
            }
        if (!handled) return
    }
}
