package com.vayunmathur.findfamily.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.findfamily.data.WatchDeviceLocationStore
import com.vayunmathur.findfamily.platform.FormFactor
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import kotlinx.coroutines.CancellationException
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
    val APP_ID: String = ConduitProtocol.routeKey(WearFindFamilyProtocol.SNAPSHOT_PATH)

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
 * Receiver for the Watch conduit's scheduled push sync: the phone
 * Watch app fires [ConduitSync.ACTION] (signature permission
 * [ConduitSync.PERMISSION], package-addressed to this app) meaning
 * "push your current snapshot to your watch counterpart now". The
 * response is the existing conduit publish — the same path the
 * Connected and data-change triggers use — never a UI or a user
 * prompt. When this process was dead, [WearFindFamilySync.awaitBoundAndPublish]
 * waits for the conduit service binding before finishing [goAsync].
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {
    // Broad catch is deliberate: conduit binding and Room snapshot publish cross
    // IPC and storage boundaries; failures must be logged and pending.finish()
    // must always execute.
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val isWatch = FormFactor.isWatch(context)
        val handled =
            ConduitSyncTriggerHandler.handle(
                intent.action,
                intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
            ) {
                val appContext = context.applicationContext
                if (isWatch) {
                    runCatching { WatchLocationWorker.enqueue(appContext) }
                        .onFailure { Log.status(TAG, "watch location worker enqueue failed", it) }
                    if (!WatchLocationPublisher.hasLocationPermission(appContext)) return@handle
                    val pending = goAsync()
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    scope.launch {
                        try {
                            WatchLocationPublisher.publishNowSuspend(
                                appContext,
                                force = false,
                                activeFixTimeoutOverrideMs = WATCH_SYNC_FIX_TIMEOUT_MS,
                                awaitBoundTimeoutMs = WATCH_SYNC_AWAIT_BOUND_MS,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.status(TAG, "watch conduit sync trigger failed", e)
                        } finally {
                            pending?.finish()
                            scope.cancel()
                        }
                    }
                    return@handle
                }
                val pending = goAsync()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scope.launch {
                    try {
                        val sync = WearFindFamilySync.get(appContext)
                        sync.start()
                        sync.awaitBoundAndPublish(timeoutMs = AWAIT_BOUND_TIMEOUT_MS)
                        val latestWatchAt = WatchDeviceLocationStore.get(appContext).latest.value?.updatedAtMillis ?: 0L
                        if (latestWatchAt <= 0L || System.currentTimeMillis() - latestWatchAt >= WATCH_REFRESH_STALE_MS) {
                            sync.requestWatchLocation()
                        }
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
        if (!handled) return
    }

    /** Constants for [ConduitSyncTriggerReceiver]. */
    companion object {
        private const val TAG = "ConduitSyncTrigger"
        internal const val AWAIT_BOUND_TIMEOUT_MS = 7_000L
        private const val WATCH_SYNC_FIX_TIMEOUT_MS = 5_000L
        private const val WATCH_SYNC_AWAIT_BOUND_MS = 3_000L
        private const val WATCH_REFRESH_STALE_MS = 10 * 60_000L
    }
}
