package com.vayunmathur.email.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.email.platform.FormFactor
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Pure trigger decision for the Watch conduit scheduled push (unit-tested). */
object ConduitSyncTriggerHandler {
    val APP_ID: String = ConduitProtocol.routeKey(WearEmailProtocol.SNAPSHOT_PATH)

    fun handle(
        action: String?,
        appId: String?,
        publish: () -> Unit,
    ): Boolean = handle(action, appId, isWatch = false, publish = publish)

    fun handle(
        action: String?,
        appId: String?,
        isWatch: Boolean,
        publish: () -> Unit,
    ): Boolean {
        if (isWatch) return false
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
        if (FormFactor.isWatch(context)) return
        ConduitSyncTriggerHandler.handle(intent.action, intent.getStringExtra(ConduitSync.EXTRA_APP_ID)) {
            val pending = goAsync()
            val appContext = context.applicationContext
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope.launch {
                try {
                    WearEmailSync.get(appContext).awaitBoundAndPublish(timeoutMs = 7_000L)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    Log.status("ConduitSyncTrigger", "Wear snapshot publish failed: ${ignored.message}", ignored)
                } finally {
                    pending?.finish()
                    scope.cancel()
                }
            }
        }
    }
}
