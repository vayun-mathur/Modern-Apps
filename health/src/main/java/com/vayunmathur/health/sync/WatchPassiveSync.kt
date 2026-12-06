package com.vayunmathur.health.sync

import android.content.Context
import com.vayunmathur.health.domain.WatchPassiveSummary
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Publishes the watch passive summary to the phone as a conduit data item
 * (`/health/passive-summary`, appId `health`). Data items are latest-wins
 * and replay on registration, so a summary produced while the phone app is
 * dead still lands when it next runs. No Bluetooth permission here — the
 * Watch app's conduit owns the link.
 */
object WatchPassiveSync {
    const val SUMMARY_PATH = "/health/passive-summary"
    const val APP_ID = "health"

    fun publish(context: Context, summary: WatchPassiveSummary) {
        val node = WearLinkClientNode(context.applicationContext, APP_ID, object : WearLinkListener {})
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            node.start()
            runCatching { node.putData(SUMMARY_PATH, summary.encode().encodeToByteArray()) }
            node.stop()
        }
    }
}
