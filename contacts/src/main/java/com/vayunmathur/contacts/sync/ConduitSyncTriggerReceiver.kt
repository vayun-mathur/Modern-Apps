package com.vayunmathur.contacts.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.contacts.platform.FormFactor
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Decides whether an incoming intent is this app's sync trigger and,
 * if so, invokes [publish]. Pure (no Android types) so the decision is
 * unit-tested; the receiver below supplies the platform values.
 */
object ConduitSyncTriggerHandler {
    /** Conduit appId this app pushes under (first segment of its snapshot paths). */
    val APP_ID: String = ConduitProtocol.routeKey(WearContactsProtocol.MANIFEST_PATH)

    /**
     * True (and [publish] invoked) only for the [ConduitSync.ACTION]
     * intent addressed to [APP_ID]; anything else is ignored.
     */
    fun handle(
        action: String?,
        appId: String?,
        publish: () -> Unit,
    ): Boolean {
        if (!ConduitSync.isTrigger(action, appId, APP_ID)) return false
        publish()
        return true
    }
}

/**
 * Reference receiver for the Watch conduit's scheduled push sync: the
 * phone Watch app fires [ConduitSync.ACTION] (signature permission
 * [ConduitSync.PERMISSION], package-addressed to this app) meaning
 * "push your current contacts snapshot to your watch counterpart
 * now". Reuses the process-wide [WearContactsSync] singleton and awaits
 * conduit bind + publish before finishing `goAsync()`. Ignored on watches.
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
            ) {
                val pending = goAsync()
                val sync = WearContactsSync.get(context.applicationContext)
                sync.scope.launch(Dispatchers.IO) {
                    try {
                        sync.awaitBoundAndPublish(
                            timeoutMs = WearContactsSync.DEFAULT_BOUND_PUBLISH_TIMEOUT_MS,
                        )
                    } finally {
                        pending.finish()
                    }
                }
            }
        if (!handled) return
    }
}
