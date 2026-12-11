package com.vayunmathur.wallet.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.wallet.platform.FormFactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Pure sync-trigger decision; unit-testable without Android types. */
object ConduitSyncTriggerHandler {
    val APP_ID: String = ConduitProtocol.routeKey(WalletWearProtocol.SNAPSHOT_PATH)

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
 * Receiver for the Watch conduit's scheduled push sync: pushes the
 * current pass snapshot over the conduit. Exported only under the
 * CONDUIT signature permission; inert on watches. No UI, no prompt.
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        ConduitSyncTriggerHandler.handle(intent.action, intent.getStringExtra(ConduitSync.EXTRA_APP_ID)) {
            val pending = goAsync()
            val sync = WearWalletSync.get(context.applicationContext)
            sync.scope.launch {
                try {
                    runCatching {
                        sync.awaitBoundAndPublish(timeoutMs = WearWalletSync.DEFAULT_BOUND_PUBLISH_TIMEOUT_MS)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.status(TAG, "scheduled pass snapshot publish failed", e)
                    }
                } finally {
                    pending.finish()
                }
            }
        }
    }

    /** Logging tag for [ConduitSyncTriggerReceiver]. */
    companion object {
        private const val TAG = "ConduitSyncTriggerReceiver"
    }
}
