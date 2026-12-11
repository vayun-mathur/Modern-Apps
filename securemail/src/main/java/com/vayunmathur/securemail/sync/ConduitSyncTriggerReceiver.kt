package com.vayunmathur.securemail.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.securemail.platform.FormFactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Pure trigger decision for the Watch conduit scheduled push (unit-tested). */
object ConduitSyncTriggerHandler {
    val APP_ID: String = ConduitProtocol.routeKey(WearSecureMailProtocol.SNAPSHOT_PATH)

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
    // Broad catch is deliberate: BroadcastReceiver work must finish pendingResult and never crash.
    @Suppress("TooGenericExceptionCaught")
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
                    WearSecureMailSync.get(appContext).awaitBoundAndPublish(timeoutMs = TRIGGER_TIMEOUT_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "conduit sync trigger failed", e)
                } finally {
                    pending?.finish()
                    scope.cancel()
                }
            }
        }
    }

    private companion object {
        const val TAG = "ConduitSyncTrigger"
        const val TRIGGER_TIMEOUT_MS = 7_000L
    }
}
