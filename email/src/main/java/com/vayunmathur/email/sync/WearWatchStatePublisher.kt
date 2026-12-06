package com.vayunmathur.email.sync

import android.content.Context
import com.vayunmathur.email.data.WearEmailStore
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailWatchState
import kotlinx.serialization.encodeToString

/** Watch -> phone received-state publisher (kept for parity with the other merged apps). */
object WearWatchStatePublisher {
    suspend fun publish(context: Context) {
        val store = WearEmailStore.get(context)
        val state =
            WearEmailWatchState(store.appliedGeneratedAtMillis, store.messages.value.size, store.pendingOps.value.size)
        WearLinkBridge
            .get(
                context,
            ).putData(
                WearEmailProtocol.WATCH_STATE_PATH,
                WearEmailProtocol.json.encodeToString(state).encodeToByteArray(),
            )
    }

    suspend fun requestSnapshot(context: Context) {
        WearLinkBridge.requestSync(context)
    }
}
