package com.vayunmathur.camera.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.camera.platform.WearCameraSync
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync

/**
 * Decides whether an incoming intent is this app's sync trigger.
 * Pure (no Android types) so the decision is unit-tested.
 */
object ConduitSyncTriggerHandler {
    /** Conduit appId this app pushes under (first segment of its state paths). */
    val APP_ID: String = ConduitProtocol.routeKey(WearCameraProtocol.STATE_PATH)

    /** True (and [start] invoked) only for the [ConduitSync.ACTION] intent addressed to [APP_ID]. */
    fun handle(
        action: String?,
        appId: String?,
        start: () -> Unit,
    ): Boolean {
        if (!ConduitSync.isTrigger(action, appId, APP_ID)) return false
        start()
        return true
    }
}

/**
 * Receiver for the Watch conduit's scheduled push sync: starting
 * [WearCameraSync] registers the conduit client, which replays any
 * queued watch op — including an OPEN_ON_PHONE handoff sent while this
 * process was dead, which then launches Camera. No UI is shown by the
 * receiver itself; the launch, when one is queued, is the handoff's.
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        ConduitSyncTriggerHandler.handle(
            intent.action,
            intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
        ) {
            WearCameraSync.get(context.applicationContext).start()
        }
    }
}
