package com.vayunmathur.todo.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.todo.WearTodoProtocol
import com.vayunmathur.todo.platform.FormFactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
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
    val APP_ID: String = ConduitProtocol.routeKey(WearTodoProtocol.CATALOG_PATH)

    /**
     * True (and [publish] invoked) only for the [ConduitSync.ACTION]
     * intent addressed to [APP_ID]; anything else is ignored.
     */
    fun handle(
        action: String?,
        appId: String?,
        publish: () -> Unit,
    ): Boolean = handle(action, appId, isWatch = false, publish = publish)

    /**
     * Same as [handle], additionally guarding against watch devices so a watch
     * never starts phone sync or Room on a scheduled sync-trigger broadcast.
     */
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

/**
 * Receiver for the Watch conduit's scheduled push sync: the phone
 * Watch app fires [ConduitSync.ACTION] (signature permission
 * [ConduitSync.PERMISSION], package-addressed to this app) meaning
 * "push your current snapshot to your watch counterpart now". The
 * response is the existing conduit publish — the same path the
 * Connected and data-change triggers use — never a UI or a user
 * prompt. When this process was dead, [WearTodoSync.awaitBoundAndPublish]
 * awaits conduit binding inside [goAsync] before releasing the receiver.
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
                val handler = CoroutineExceptionHandler { _, throwable ->
                    Log.error(TAG, "scheduled sync trigger uncaught failure", throwable)
                }
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
                scope.launch {
                    try {
                        publishScheduledSync(appContext)
                    } finally {
                        pending?.finish()
                        scope.cancel()
                    }
                }
            }
        if (!handled) return
    }

    // Broad catch: Room/conduit IPC failures during a background broadcast must be logged
    // and must never abort pending.finish() or crash the broadcast receiver process.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun publishScheduledSync(appContext: Context) {
        try {
            WearTodoSync.get(appContext).awaitBoundAndPublish(timeoutMs = AWAIT_BOUND_TIMEOUT_MS)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.error(TAG, "scheduled sync trigger publish failed", e)
        }
    }

    private companion object {
        const val TAG = "ConduitSyncTriggerReceiver"
        const val AWAIT_BOUND_TIMEOUT_MS = 7_000L
    }
}
