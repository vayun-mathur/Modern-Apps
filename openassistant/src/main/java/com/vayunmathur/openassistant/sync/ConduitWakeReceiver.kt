package com.vayunmathur.openassistant.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitWakeContract
import com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol
import com.vayunmathur.openassistant.platform.FormFactor

/**
 * Wakes the phone OpenAssistant process when a watch voice query arrives at
 * the phone conduit while OpenAssistant is dead or cached-frozen.
 */
class ConduitWakeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        val appId = ConduitProtocol.routeKey(WearAssistantProtocol.QUERY_PATH)
        if (!ConduitWakeContract.shouldHandle(
                intent.action,
                intent.getStringExtra(ConduitWakeContract.EXTRA_APP_ID),
                appId,
            )
        ) {
            return
        }
        val path = intent.getStringExtra(ConduitWakeContract.EXTRA_PATH) ?: return
        if (path != WearAssistantProtocol.QUERY_PATH) return
        val body = intent.getByteArrayExtra(ConduitWakeContract.EXTRA_BODY) ?: return
        WearAssistantSync.get(context.applicationContext).handleQueryPayload(body)
    }
}
