package com.vayunmathur.securemail.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Pure trigger decision for the Watch conduit scheduled push (unit-tested). */
object ConduitSyncTriggerHandler {
    val APP_ID: String = ConduitProtocol.routeKey(WearSecureMailProtocol.SNAPSHOT_PATH)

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

/** Fires the existing conduit publish when the phone Watch app asks for a push. No UI, no prompt. */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        ConduitSyncTriggerHandler.handle(intent.action, intent.getStringExtra(ConduitSync.EXTRA_APP_ID)) {
            val pending = goAsync()
            val appContext = context.applicationContext
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope.launch {
                try {
                    val sync = WearSecureMailSync.get(appContext)
                    sync.start()
                    sync.triggerPush()
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
