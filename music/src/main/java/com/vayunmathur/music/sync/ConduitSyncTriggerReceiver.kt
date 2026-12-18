package com.vayunmathur.music.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.music.platform.FormFactor
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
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
    val APP_ID: String = ConduitProtocol.routeKey(WearMusicProtocol.PLAYBACK_PATH)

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
 * prompt. When this process was dead, the sync's Connected trigger
 * republishes as soon as the conduit bind reports the link up.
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
                val appContext = context.applicationContext
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scope.launch {
                    try {
                        runCatching { WearMusicSync.triggerPushAndWait(appContext) }
                            .onFailure { error ->
                                if (error is CancellationException) throw error
                                Log.error("ConduitSyncTriggerReceiver", "Triggered music sync push failed", error)
                            }
                    } finally {
                        pending.finish()
                        scope.cancel()
                    }
                }
            }
        if (!handled) return
    }
}
