package com.vayunmathur.camera.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.camera.platform.FormFactor
import com.vayunmathur.camera.platform.WearCameraSync
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides whether an incoming intent is this app's sync trigger.
 * Pure (no Android types) so the decision is unit-tested.
 */
object ConduitSyncTriggerHandler {
    /** Conduit appId this app pushes under (first segment of its state paths). */
    val APP_ID: String = ConduitProtocol.routeKey(WearCameraProtocol.STATE_PATH)

    /** True (and [start] invoked) only on a phone for the [ConduitSync.ACTION] intent addressed to [APP_ID]. */
    fun handle(
        action: String?,
        appId: String?,
        isWatch: Boolean = false,
        start: () -> Unit,
    ): Boolean {
        if (isWatch) return false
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
 * Inert on watches and bounded via [goAsync] so the process stays alive
 * long enough for conduit registration/replay without risking ANR.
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
            val pendingResult = goAsync()
            val sync = WearCameraSync.get(context.applicationContext)
            sync.start()
            if (pendingResult != null) {
                receiverScope.launch {
                    try {
                        withTimeoutOrNull(SYNC_TRIGGER_TIMEOUT_MS) {
                            sync.awaitInitialSyncSettlement()
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "ConduitSyncTrigger"
        const val SYNC_TRIGGER_TIMEOUT_MS = 5_000L
        val receiverScope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
                Log.error(TAG, "Unhandled error in conduit sync trigger", e)
            },
        )
    }
}
