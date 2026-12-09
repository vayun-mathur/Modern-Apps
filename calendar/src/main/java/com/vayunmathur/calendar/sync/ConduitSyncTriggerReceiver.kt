package com.vayunmathur.calendar.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.calendar.platform.FormFactor
import com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Decides whether an incoming intent is this app's sync trigger and,
 * if so, invokes [publish]. Pure (no Android types) so the decision is
 * unit-tested; the receiver below supplies the platform values.
 */
object ConduitSyncTriggerHandler {
    /** Conduit appId this app pushes under (first segment of its snapshot paths). */
    val APP_ID: String = ConduitProtocol.routeKey(WearCalendarProtocol.SNAPSHOT_PATH)

    /**
     * True (and [publish] invoked) only on a phone for the [ConduitSync.ACTION]
     * intent addressed to [APP_ID]; ignored on watches and for other intents.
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
 * "push your current snapshot to your watch counterpart now". Reuses the
 * process-wide [WearCalendarSync] singleton and awaits conduit bind +
 * publish inside `goAsync()` before calling `pending.finish()`. Ignored
 * on watches.
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        ConduitSyncTriggerHandler.handle(
            action = intent.action,
            appId = intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
            isWatch = false,
        ) {
            val pending = goAsync()
            val sync = WearCalendarSync.get(context.applicationContext)
            sync.scope.launch(Dispatchers.IO) {
                try {
                    sync.awaitBoundAndPublish(
                        timeoutMs = WearCalendarSync.DEFAULT_BOUND_PUBLISH_TIMEOUT_MS,
                    )
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
